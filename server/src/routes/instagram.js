import { Router } from 'express';
import { nanoid } from 'nanoid';
import { query } from '../db.js';
import { hub } from '../hub.js';
import { HOUSEHOLD_ID } from '../seed.js';
import { recipeRow } from '../serialize.js';
import { validateInstagramUrl, InstagramUrlError } from '../instagram.js';
import { importInstagramReel, generateFallbackTitle } from '../instagram-import.js';
import { mirrorImage } from './media.js';

export const instagram = Router();

// Import a recipe from an Instagram Reel. Mirrors /recipes/scrape-async
// (routes/scrape.js): placeholder insert -> 202 + hub 'create' -> fire-and-
// forget background fetch+structure -> onStatus merge-writes -> final UPDATE
// + hub 'update'. Deliberately NOT deduplicated (no source_key, unlike
// scrape/MealDB import): every share always inserts a brand-new row, so a
// failed or still-processing attempt is never silently reused/overwritten
// by a later share — of the same Reel or a different one. A previous
// version reused an existing row keyed on the normalized URL and retried a
// prior `error` in place, which meant re-sharing (or racing) the same Reel
// clobbered whatever was already there.
// body: { url } -> 202 { ...recipeRow }
instagram.post('/recipes/instagram-async', async (req, res) => {
  const inputUrl = String((req.body || {}).url || '').trim();
  if (!inputUrl) return res.status(400).json({ error: 'url required' });

  try {
    validateInstagramUrl(inputUrl);
  } catch (e) {
    return res.status(400).json({ error: e instanceof InstagramUrlError ? 'not an instagram reel url' : 'invalid url' });
  }

  const id = nanoid();
  // Placeholder name while queued/processing, and the ultimate fallback if
  // the import fails AND the AI can't even title it from the caption — a
  // random suffix so simultaneous failed shares stay visually distinct
  // instead of collapsing into an indistinguishable blank/duplicate title.
  const placeholderName = `Recept ${Math.floor(1000 + Math.random() * 9000)}`;
  const placeholder = {
    name: placeholderName, description: null, image: null, servings: null, totalTime: null,
    sourceUrl: inputUrl, instagramUrl: inputUrl, ingredients: [], steps: [],
    aiStatus: 'queued', aiError: null,
  };
  const { rows } = await query(
    `INSERT INTO recipes (id, household_id, data, source_key, position)
     VALUES ($1,$2,$3,NULL,0)
     RETURNING *`,
    [id, HOUSEHOLD_ID, placeholder]
  );
  const created = recipeRow(rows[0]);
  hub.emit('create', 'recipe', created);
  res.status(202).json(created);

  // Fire-and-forget: response already sent. Progress/result reach clients only
  // over the WebSocket broadcast, same as /recipes/scrape-async.
  let lastStatus = 'queued';
  const setStatus = async (aiStatus) => {
    lastStatus = aiStatus;
    const { rows: r } = await query(
      `UPDATE recipes SET data = data || $2::jsonb, updated_at = now() WHERE id=$1 RETURNING *`,
      [id, JSON.stringify({ aiStatus })]
    );
    if (r[0]) hub.emit('update', 'recipe', recipeRow(r[0]));
  };
  try {
    const result = await importInstagramReel(inputUrl, { onStatus: setStatus });
    const doc = result?.doc;
    // Instagram's CDN sends a Cross-Origin-Resource-Policy header that blocks
    // the raw thumbnail URL from loading in a browser <img> tag (Android's
    // HTTP client isn't affected, which is why this only surfaced once the
    // web app started rendering these recipes) — mirror it into /uploads.
    const mirroredImage = await mirrorImage(doc?.image || result?.thumbnail);
    const finalData = doc
      ? {
          ...doc,
          image: mirroredImage,
          sourceUrl: inputUrl,
          instagramUrl: inputUrl,
          aiStatus: lastStatus === 'degraded' ? 'degraded' : 'done',
          aiError: null,
        }
      : {
          // Full structuring failed — ask the AI for just a title from the
          // caption it already fetched, so the recipe stays identifiable
          // (and still has its Instagram link) instead of going blank.
          // Falls back to the random-number placeholder name if there's no
          // caption or the title call itself fails.
          name: (await generateFallbackTitle(result?.caption).catch(() => null)) || placeholderName,
          description: null, image: mirroredImage, servings: null, totalTime: null,
          sourceUrl: inputUrl, instagramUrl: inputUrl, ingredients: [], steps: [],
          aiStatus: 'error', aiError: 'AI:n kunde inte tolka receptet från Instagram-inlägget.',
        };
    const { rows: r } = await query(
      `UPDATE recipes SET data=$2, updated_at=now() WHERE id=$1 RETURNING *`,
      [id, finalData]
    );
    if (r[0]) hub.emit('update', 'recipe', recipeRow(r[0]));
  } catch (e) {
    console.error(`[boet] instagram import (${id}) threw:`, e);
    const msg = e?.userFacing ? e.message : 'Kunde inte importera från Instagram. Försök igen.';
    // Same caption-derived title fallback as above; e.caption is only set
    // when importInstagramReel had already fetched a caption before failing.
    const fallbackTitle = await generateFallbackTitle(e?.caption).catch(() => null);
    const patch = { aiStatus: 'error', aiError: msg };
    if (fallbackTitle) patch.name = fallbackTitle;
    const { rows: r } = await query(
      `UPDATE recipes SET data = data || $2::jsonb, updated_at = now() WHERE id=$1 RETURNING *`,
      [id, JSON.stringify(patch)]
    );
    if (r[0]) hub.emit('update', 'recipe', recipeRow(r[0]));
  }
});
