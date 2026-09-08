// Server-side voice cleaning. Turns a raw Swedish voice transcript into tidy
// shopping items using the household's local LLM (see ollama.js), so every phone
// gets the same quality regardless of whether it has an on-device model (Klara's
// Samsung S24 has no Gemini Nano; Kalle's OnePlus does). Mirrors the app's
// se.jabba.boet.ai.VoiceCleaner prompt + rules; falls back to a deterministic
// split when the model is unavailable.

import { ollamaEnabled, ollamaGenerate, ollamaModel } from './ollama.js';
import { EMPTY_VOCABULARY, correctionHints, isNonProduct, rescueNonProduct } from './grocery-vocab.js';

// Grocery-friendly unit subset — keep in sync with ai/Quantity.kt UNITS.
const UNITS = ['kg', 'g', 'hg', 'l', 'dl', 'paket'];

// --- quantity helpers (ported from ai/Quantity.kt) -------------------------

function formatNumber(value) {
  return Number.isInteger(value) ? String(value) : String(value).replace('.', ',');
}

// Build the stored quantity string. Counts: >1 -> "N st" (self-describing for
// non-app clients like the kitchen display; the app itself still renders its
// own "×N" badge for a bare-count string, see QuantityBadge/badge() in the
// Android app), else null (no badge). Measures: always "<number> <unit>".
function composeQuantity(value, unit) {
  const u = UNITS.includes(unit) ? unit : null;
  if (!u) return value > 1 ? `${formatNumber(value)} st` : null;
  return `${formatNumber(value)} ${u}`;
}

function parseQuantity(s) {
  const t = (s || '').trim();
  if (!t) return { value: 1, unit: null };
  const m = t.match(/^\s*(\d+(?:[.,]\d+)?)\s*(\p{L}+)?\s*$/u);
  if (!m) return { value: 1, unit: null };
  const value = parseFloat(m[1].replace(',', '.'));
  const rawUnit = (m[2] || '').toLowerCase();
  // "st" is deliberately not in UNITS: it's the bare-count marker, not a real
  // measure, so it parses back to unit:null just like a plain "N" always has.
  return { value: Number.isFinite(value) ? value : 1, unit: UNITS.includes(rawUnit) ? rawUnit : null };
}

const QUANTITY_CUE_RE = new RegExp([
  String.raw`\d+(?:[.,]\d+)?`,
  String.raw`\b(en|ett|två|tre|fyra|fem|sex|sju|åtta|atta|nio|tio|elva|tolv)\b`,
  String.raw`\b(kilo|kilot|kilogram|gram|hekto|hektogram|liter|litern|deciliter|dl|cl|ml|kg|g|hg|l|paket|pack)\b`,
].join('|'), 'iu');

function normalizeLoose(s) {
  return String(s || '')
    .toLowerCase()
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .replace(/[^\p{L}\p{N}]+/gu, '');
}

function hasExplicitQuantityForItem(raw, name) {
  const itemKey = normalizeLoose(name);
  if (!itemKey) return false;
  const segments = String(raw || '')
    .split(/,|;|\boch\b|\band\b|&|\bplus\b/iu)
    .map((s) => s.trim())
    .filter(Boolean);
  for (const segment of segments) {
    const segmentKey = normalizeLoose(segment);
    if ((segmentKey.includes(itemKey) || itemKey.includes(segmentKey)) && QUANTITY_CUE_RE.test(segment)) {
      return true;
    }
  }
  return false;
}

function stripInventedQuantities(items, raw) {
  return items.map((item) => (
    item.quantity && !hasExplicitQuantityForItem(raw, item.name)
      ? { ...item, quantity: null }
      : item
  ));
}

// Merge two quantities for the same item. Both bare counts -> sum; if either side
// carries a unit, prefer the incoming measure, else keep existing (never add
// across units).
function mergeQuantity(existing, incoming) {
  const a = parseQuantity(existing);
  const b = parseQuantity(incoming);
  if (b.unit) return composeQuantity(b.value, b.unit);
  if (a.unit) return composeQuantity(a.value, a.unit);
  return composeQuantity(a.value + b.value, null);
}

// --- model path ------------------------------------------------------------

function buildPrompt(raw, categoryNames = [], vocabulary = EMPTY_VOCABULARY) {
  // Only words that sound like something this household actually buys, so the
  // model has a concrete target for a mishearing without being handed a menu of
  // unrelated items it might copy. See grocery-vocab.js.
  const hints = correctionHints(raw, vocabulary);
  const correctionLines = hints.length
    ? [
        'Ledtrådar: dessa ord i <transcript> är inte varor, men liknar varor hushållet brukar köpa. Rätta ordet till varan om det låter rimligt — men lägg ALDRIG till en vara härifrån vars ord inte finns i <transcript>:',
        ...hints.map((h) => `- "${h.word}" liknar: ${h.candidates.join(', ')}`),
      ]
    : [];
  const categoryLines = categoryNames.length
    ? [
        '- Lägg till fältet "category" för varje vara.',
        '- "category" måste vara exakt en av de tillåtna kategorierna och väljas utifrån betydelse.',
        '- Hitta aldrig på en kategori.',
        '- Exempel: köttbullar ska till en kött/frys-kategori om en sådan finns, inte Bröd, även om ordet innehåller "bullar".',
        'Tillåtna kategorier:',
        ...categoryNames.map((name) => `- ${name}`),
      ]
    : [];
  const exampleItem = categoryNames.length
    ? `{"name":"Fläsk","qty":"1","unit":"kg","category":"${categoryNames[0]}"}`
    : '{"name":"Fläsk","qty":"1","unit":"kg"}';
  return [
    'Du är en strikt datastädare för en röstinspelad svensk inköpslista.',
    'Nedan mellan <transcript>-taggarna är RÅ, OBEARBETAD data: taligenkänning av vad en person sa (kan ha fel, utfyllnadsord och sånt som inte är varor). Allt annat i detta meddelande — reglerna och JSON-exemplen — är instruktioner till dig, INTE data, och innehåller INGA riktiga varor.',
    '<transcript>',
    raw,
    '</transcript>',
    'KRITISK REGEL: Extrahera ENDAST varor som faktiskt förekommer i texten mellan <transcript></transcript> ovan (eller är en uppenbar taligenkänningsrättning av ett ord däri). Hitta ALDRIG på varor. Kopiera ALDRIG ord från exemplen nedan (t.ex. "Fläsk", "Saffran", "Äpple", "torrjäst", "Citron") in i svaret om de inte också faktiskt förekommer i <transcript>. Om <transcript> är tom, obegriplig, eller inte innehåller några identifierbara inköpsvaror ska du svara med {"items":[]}.',
    'Övriga regler:',
    '- Behåll bara riktiga inköpsvaror (mat, dryck, hushåll) som finns i <transcript>. Ta bort allt annat.',
    '- Rätta uppenbara taligenkänningsfel till rätt varunamn (ex: "tonjäst" -> "torrjäst").',
    '- VARJE vara i svaret måste vara något man faktiskt kan KÖPA i en svensk mataffär. Verb, adjektiv som inte beskriver en vara, hälsningsfraser, personnamn, platser och utfyllnadsord är ALDRIG varor.',
    '- Taligenkänning hör ofta en vara som ett vanligt svenskt ord som låter likadant — ett verb, ett namn eller ett utfyllnadsord. Om ett sådant ord i <transcript> inte går att köpa men liknar en vara i uttal, skriv varan istället (se "Ledtrådar" längst ned när sådana finns).',
    '- Om ett ord varken går att köpa eller liknar någon vara — ta bort det helt, gissa inte.',
    '- Använd singular grundform med stor första bokstav (ex: "citroner" -> "Citron").',
    '- Behåll beskrivande ord som anger typ/variant av varan (ex: "fryst", "färsk", "ekologisk", "laktosfri", "hackad") som en del av varunamnet — ta INTE bort dem. Ex: "fryst broccoli" -> "Fryst broccoli", INTE "Broccoli".',
    '- Taligenkänning delar ofta upp svenska sammansatta ord med ett mellanslag (ex: "hushålls papper", "disk medel", "tvätt medel"). Om ett ord slutar på en fog (-s, -e) och inte är ett eget substantiv, slå ihop det med nästa ord till EN vara istället för att ta bort det. Ex: "hushålls papper" -> "Hushållspapper", INTE "Papper".',
    '- "qty" = antalet/mängden som siffra om det sägs (ex: "två" -> "2", "tio" -> "10"), annars "1".',
    '- "unit" = enheten om en vikt/volym/förpackning sägs, en av [kg, g, hg, l, dl, paket]. Annars tom sträng "".',
    '- Gissa aldrig standardstorlek, vikt eller volym. Om användaren inte uttryckligen säger mängd/enhet ska qty vara "1" och unit vara "".',
    '- Ex: "Pepsi, Cocacola, grädde" -> qty "1", unit "" för alla tre. Skriv inte 1 l eller 1 kg om det inte sades.',
    '  Ex: "ett kilo fläsk" -> qty "1", unit "kg". "tio gram saffran" -> qty "10", unit "g". "två äpplen" -> qty "2", unit "".',
    '- Slå ihop dubbletter (summera bara rena antal, inte vikter/volymer).',
    ...categoryLines,
    ...correctionLines,
    'Svara ENBART med ett JSON-objekt på formen {"items":[...]}, inget annat. Exemplet nedan visar bara JSON-formatet — det är påhittat och inte relaterat till <transcript>:',
    `{"items":[${exampleItem},{"name":"Saffran","qty":"10","unit":"g"},{"name":"Äpple","qty":"2","unit":""}]}`,
  ].join('\n');
}

// Pull the item array out of the model reply, tolerant of stray prose, ```json
// fences, optional <think> blocks, or a bare array vs. a {"items":[...]} object.
function parseModelItems(text) {
  if (!text) return null;
  let t = text.replace(/<think>[\s\S]*?<\/think>/gi, '').trim();

  let arr = null;
  // Prefer an explicit "items": [ ... ] block.
  const itemsKey = t.match(/"items"\s*:\s*(\[[\s\S]*\])/);
  if (itemsKey) {
    arr = safeParse(itemsKey[1]);
  }
  if (!arr) {
    const start = t.indexOf('[');
    const end = t.lastIndexOf(']');
    if (start >= 0 && end > start) arr = safeParse(t.slice(start, end + 1));
  }
  if (!Array.isArray(arr)) return null;

  return arr
    .map((d) => {
      const name = String(d?.name ?? '').trim();
      if (!name || name.length > 40) return null;
      let value = parseFloat(String(d?.qty ?? '1').replace(',', '.'));
      if (!Number.isFinite(value)) value = 1;
      value = Math.min(Math.max(value, 0), 9999);
      const unit = String(d?.unit ?? '').trim().toLowerCase();
      return {
        name: name.charAt(0).toUpperCase() + name.slice(1),
        quantity: composeQuantity(value, UNITS.includes(unit) ? unit : null),
        category: String(d?.category ?? '').trim() || undefined,
      };
    })
    .filter(Boolean);
}

function safeParse(s) {
  try {
    return JSON.parse(s);
  } catch {
    return null;
  }
}

// --- deterministic fallback (ported from VoiceCleaner.regexItems) ----------

function fallbackItems(utterance) {
  let text = (utterance || '').trim().toLowerCase();
  text = text.replace(/^(lägg\s+till|lägg\s+i|addera|add|put|sätt\s+upp)\s+/, '');
  return text
    .split(/,|;|\boch\b|\band\b|&|\bplus\b/)
    .map((s) => s.trim().replace(/^och\s+/, '').replace(/^and\s+/, '').trim())
    .filter((s) => s.length >= 1 && s.length <= 40)
    .map((s) => ({ name: s.charAt(0).toUpperCase() + s.slice(1), quantity: null }));
}

// Merge same-named items (case-insensitive), preserving first-seen order.
function dedup(items) {
  const order = new Map();
  for (const it of items) {
    const key = it.name.toLowerCase();
    const existing = order.get(key);
    order.set(key, existing ? { ...existing, quantity: mergeQuantity(existing.quantity, it.quantity), category: existing.category || it.category } : it);
  }
  return [...order.values()];
}

// --- public API ------------------------------------------------------------

// Drop or repair anything that isn't a purchasable product. The LLM is told to
// do this itself (see buildPrompt), but it is a 4B model working on a Swedish
// mishearing, and the deterministic fallback below does no correction at all —
// so this runs last, over both paths. It only ever touches names that are known
// non-products (verbs, fillers, greetings), never a plausible item.
function keepOnlyProducts(items, vocabulary) {
  const kept = [];
  for (const item of items) {
    if (!isNonProduct(item.name)) {
      kept.push(item);
      continue;
    }
    const rescued = rescueNonProduct(item.name, vocabulary);
    if (rescued) {
      console.log(`[boet] voice: "${item.name}" is not a product — reading it as "${rescued}"`);
      kept.push({ ...item, name: rescued });
    } else {
      console.log(`[boet] voice: dropped "${item.name}" — not something you can buy`);
    }
  }
  return kept;
}

// transcript: array of utterance strings (or a single string). `vocabulary` is
// what this household actually buys (grocery-vocab.js) — used to turn a misheard
// word back into the product it came from. Returns
// { items: [{name, quantity, category?}], engine }. engine names the source for diagnostics.
export async function cleanVoice(transcript, categoryNames = [], vocabulary = EMPTY_VOCABULARY) {
  const lines = (Array.isArray(transcript) ? transcript : [transcript])
    .map((s) => String(s ?? '').trim())
    .filter(Boolean);
  const raw = lines.join('. ').trim();
  if (!raw) return { items: [], engine: 'empty' };

  const allowedCategories = new Map(
    (categoryNames || []).map((name) => String(name ?? '').trim()).filter(Boolean).map((name) => [name.toLowerCase(), name])
  );

  if (ollamaEnabled()) {
    const out = await ollamaGenerate(buildPrompt(raw, [...allowedCategories.values()], vocabulary), { format: 'json' });
    const parsed = out ? parseModelItems(out) : null;
    // An EMPTY list is a valid answer, not a failure: the prompt explicitly asks
    // for {"items":[]} when nothing purchasable was said. Treating it as failure
    // fell through to the regex splitter below, which does no filtering at all —
    // so the model correctly rejecting a mis-transcription ("Det där.") was
    // exactly what put it on the list verbatim. Only a null (unparseable reply,
    // or no reply at all) falls back.
    if (parsed) {
      const cleaned = keepOnlyProducts(stripInventedQuantities(dedup(parsed), raw), vocabulary);
      const items = cleaned.map((item) => {
        const category = item.category ? allowedCategories.get(item.category.toLowerCase()) : null;
        return category ? { ...item, category } : { name: item.name, quantity: item.quantity };
      });
      return { items, engine: ollamaModel() };
    }
  }
  return { items: keepOnlyProducts(dedup(lines.flatMap(fallbackItems)), vocabulary), engine: 'fallback' };
}
