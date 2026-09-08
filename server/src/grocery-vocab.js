// Keeping voice-added items to things you can actually buy in a store.
//
// Speech recognition on a short, noisy kitchen clip regularly mishears a
// grocery noun as a similar-sounding ordinary Swedish word — observed: "gurka"
// -> "bruka" (a verb, not something you can buy). The cleaning LLM has no
// reason to doubt a word that looks like perfectly normal Swedish, so the verb
// sails through and lands on the list. Three defences, cheapest first:
//
//   1. speechHint()          — biases Whisper's decoder toward real grocery
//                              words via its `prompt` field, so the mishearing
//                              mostly doesn't happen in the first place.
//   2. correctionHints()     — feeds the LLM the household's own product names
//                              that sound like words in the transcript, so it
//                              can rewrite "bruka" -> "Gurka" instead of
//                              trusting it. Deliberately narrow: only words
//                              close to something actually said get offered, so
//                              the model has nothing irrelevant to copy.
//   3. rescueNonProduct()    — last resort, also covers the no-LLM fallback
//                              path: a name that is certainly not a product (a
//                              known Swedish verb/filler/greeting) is snapped
//                              to the closest thing the household buys, or
//                              dropped when nothing is close. Never touches a
//                              name that could be a product.

import { query } from './db.js';
import { CATEGORY_KEYWORDS, normalizeKey } from './categorize.js';

// English aliases the categorizer carries so a manually typed "milk" still
// lands in Mejeri. They must not go into the Whisper hint: the prompt is decoder
// context, and seeding English words into a Swedish transcription invites the
// model to answer in English.
const ENGLISH_ALIASES = new Set([
  'apple', 'bread', 'milk', 'yogurt', 'butter', 'cheese', 'egg', 'chicken',
  'sausage', 'ham', 'steak', 'fish', 'salmon', 'shrimp', 'tuna', 'turkey',
  'frozen', 'rice', 'flour', 'sugar', 'oil', 'mayo', 'coffee', 'tea', 'candy',
  'chocolate', 'cookies', 'soda', 'soap', 'shampoo', 'noodles', 'orange',
]);

// The deterministic aisle lexicon doubles as a "what groceries sound like" word
// list. Single words only — Whisper hints and fuzzy matching both work per word,
// and the multi-word entries ("krossade tomater") add no signal there. Taken one
// per category in a round robin rather than alphabetically, because the hint gets
// truncated to fit Whisper's prompt budget and a straight A-Z sort would spend
// the whole budget on the fruit aisle.
const CORE_TERMS = (() => {
  const aisles = Object.values(CATEGORY_KEYWORDS)
    .map((words) => words.filter((w) => !w.includes(' ') && !ENGLISH_ALIASES.has(w)));
  const out = [];
  const seen = new Set();
  for (let i = 0; i < Math.max(...aisles.map((a) => a.length)); i++) {
    for (const aisle of aisles) {
      const word = aisle[i];
      if (word && !seen.has(word)) {
        seen.add(word);
        out.push(word);
      }
    }
  }
  return out;
})();

// Words speech recognition puts in a grocery transcript that are never
// products: verbs, fillers, greetings, pronouns, and talk *about* the list.
// Matched only as a whole item name, so compounds that merely contain one
// ("Bakpulver" vs "baka", "Kokosmjölk" vs "koka") are unaffected. Nouns must
// never be added here — a noun in this set would silently delete a real item.
const NON_PRODUCT_WORDS = new Set([
  // verbs (infinitive + present, the two forms speech produces)
  'bruka', 'brukar', 'brukade', 'göra', 'gör', 'gjorde', 'ta', 'tar', 'tog',
  'ha', 'har', 'hade', 'vara', 'var', 'är', 'bli', 'blir', 'blev', 'kunna',
  'kan', 'kunde', 'ska', 'skall', 'skulle', 'vill', 'ville', 'måste', 'borde',
  'behöva', 'behöver', 'behövde', 'komma', 'kommer', 'kom', 'gå', 'går',
  'gick', 'stå', 'står', 'sitta', 'sitter', 'ligga', 'ligger', 'titta',
  'tittar', 'kolla', 'kollar', 'tycka', 'tycker', 'tänka', 'tänker', 'säga',
  'säger', 'glömma', 'glömmer', 'glömde', 'handla', 'handlar', 'handlade',
  'köpa', 'köper', 'köpte', 'fixa', 'fixar', 'lägga', 'lägger', 'lade',
  'skriva', 'skriver', 'äta', 'äter', 'dricka', 'dricker', 'laga', 'lagar',
  'baka', 'bakar', 'koka', 'kokar', 'hämta', 'hämtar', 'ringa', 'ringer',
  'se', 'ser', 'veta', 'vet', 'tro', 'tror', 'önska', 'önskar', 'spara',
  'sparar', 'sluta', 'slutar', 'börja', 'börjar', 'försöka', 'försöker',
  'prata', 'pratar', 'hinna', 'hinner', 'orka', 'orkar', 'funka', 'funkar',
  // fillers and adverbs
  'kanske', 'alltså', 'liksom', 'typ', 'bara', 'lite', 'mycket', 'väldigt',
  'faktiskt', 'verkligen', 'precis', 'absolut', 'ungefär', 'sedan', 'sen', 'så',
  'också', 'ändå', 'redan', 'snart', 'idag', 'imorgon', 'ikväll', 'igår',
  'alltid', 'aldrig', 'ibland', 'hemma', 'hemifrån', 'nog',
  // greetings, acknowledgements, question words
  'hej', 'hejsan', 'tack', 'okej', 'ok', 'ja', 'nej', 'jaha', 'jaså', 'aha',
  'mm', 'hmm', 'ursäkta', 'förlåt', 'vad', 'vem', 'hur', 'när', 'varför',
  // talk about the list itself
  'lista', 'listan', 'listor', 'inköpslista', 'inköpslistan', 'handlingslista',
  'grejer', 'grejor', 'saker', 'sak', 'något', 'nåt', 'nånting', 'någonting',
  'allt', 'alltihop', 'annat', 'andra', 'resten',
  // pronouns, prepositions, conjunctions
  'där', 'här', 'sån', 'sånt', 'såna', 'sådan', 'denna', 'detta', 'dessa',
  'jag', 'du', 'han', 'hon', 'den', 'det', 'vi', 'ni', 'de', 'dom', 'mig',
  'dig', 'oss', 'min', 'mitt', 'mina', 'din', 'vår', 'vårt', 'och', 'eller',
  'men', 'för', 'till', 'från', 'med', 'utan', 'om', 'på', 'av', 'som', 'att',
  'en', 'ett',
]);

// normalizeKey() strips quantities and case but keeps punctuation, and a
// transcript is full of it ("Det där." must reduce to the words "det", "där").
// It is not changed in place because it also produces the stored
// learned_categories keys, whose shape has to stay stable.
function vocabKey(s) {
  return normalizeKey(s)
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\s]+/gu, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

// --- fuzzy matching --------------------------------------------------------

// Damerau-Levenshtein (optimal string alignment). Transpositions count as one
// edit because that is exactly what mishearing does to a word — "gurka" is
// heard as "bruka", not as five unrelated letters.
function editDistance(a, b) {
  const rows = a.length + 1;
  const cols = b.length + 1;
  let prev2 = null;
  let prev = Array.from({ length: cols }, (_, j) => j);
  for (let i = 1; i < rows; i++) {
    const cur = new Array(cols);
    cur[0] = i;
    for (let j = 1; j < cols; j++) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      cur[j] = Math.min(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost);
      if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) {
        cur[j] = Math.min(cur[j], prev2[j - 2] + cost);
      }
    }
    prev2 = prev;
    prev = cur;
  }
  return prev[cols - 1];
}

// How far a word may be from a product name and still be considered the same
// word misheard. Short words are held to a stricter budget: at two edits, a
// four-letter word is barely the same word any more.
function distanceBudget(word) {
  if (word.length <= 3) return 0;
  if (word.length <= 4) return 1;
  return 2;
}

// Household product names that sound like `word`, best first. Only the
// household's own vocabulary (what they have actually bought/favourited) is
// offered as a correction — the generic aisle lexicon is broad enough that
// matching against it turns near-misses into confident nonsense.
function nearestProducts(word, vocabulary, limit = 3) {
  const key = vocabKey(word);
  if (!key || key.length < 3) return [];
  const budget = distanceBudget(key);
  if (budget === 0) return [];
  const scored = [];
  for (const entry of vocabulary.household) {
    if (Math.abs(entry.key.length - key.length) > budget) continue;
    if (entry.key === key) continue;
    const distance = editDistance(key, entry.key);
    if (distance <= budget) scored.push({ ...entry, distance });
  }
  // Closest first; then how often the household actually buys it (the signal
  // that separates two equally-close candidates); then the shorter name.
  scored.sort((a, b) =>
    a.distance - b.distance ||
    b.weight - a.weight ||
    a.key.length - b.key.length ||
    a.key.localeCompare(b.key, 'sv'));
  return scored.slice(0, limit);
}

// --- vocabulary ------------------------------------------------------------

function capitalize(s) {
  return s.charAt(0).toUpperCase() + s.slice(1);
}

// entries: [{ name, weight }] — weight is how strongly the household is
// associated with the name (purchase count; favourites count as 1).
export function buildVocabulary(entries = []) {
  const byKey = new Map();
  for (const { name, weight = 1 } of entries) {
    const key = vocabKey(name);
    if (!key || key.length < 2 || key.length > 30) continue;
    const existing = byKey.get(key);
    if (existing) existing.weight = Math.max(existing.weight, weight);
    else byKey.set(key, { key, name: capitalize(key), weight });
  }
  const household = [...byKey.values()].sort((a, b) => b.weight - a.weight);
  return { household, has: (key) => byKey.has(key) };
}

export const EMPTY_VOCABULARY = buildVocabulary();

// Cheap cache: the vocabulary changes at shopping speed, not request speed, and
// every voice add would otherwise re-run two queries before touching Whisper.
const CACHE_TTL_MS = 60_000;
const cache = new Map();

// What this household buys: purchase history (weighted by how often) plus the
// favourites catalogue. Returns EMPTY_VOCABULARY if the queries fail — voice
// add must never break because a hint could not be built.
export async function loadHouseholdVocabulary(householdId) {
  const cached = cache.get(householdId);
  if (cached && Date.now() - cached.at < CACHE_TTL_MS) return cached.vocabulary;
  try {
    const [history, favorites] = await Promise.all([
      query(
        `SELECT name, count FROM purchase_history WHERE household_id=$1
         ORDER BY count DESC, last_added DESC LIMIT 300`,
        [householdId]
      ),
      query(`SELECT name FROM favorites WHERE household_id=$1`, [householdId]),
    ]);
    const vocabulary = buildVocabulary([
      ...history.rows.map((r) => ({ name: r.name, weight: Math.max(1, r.count || 1) })),
      ...favorites.rows.map((r) => ({ name: r.name, weight: 1 })),
    ]);
    cache.set(householdId, { at: Date.now(), vocabulary });
    return vocabulary;
  } catch (e) {
    console.warn(`[boet] vocabulary load failed: ${e?.message || e}`);
    return EMPTY_VOCABULARY;
  }
}

// --- 1. Whisper decoder bias ----------------------------------------------

// Whisper truncates its prompt to ~224 tokens, so this has to stay short: the
// household's most-bought names first (they are what actually gets said), then
// the generic aisle lexicon to fill the remainder.
const MAX_HINT_CHARS = 600;

export function speechHint(vocabulary = EMPTY_VOCABULARY) {
  const seen = new Set();
  const words = [];
  let length = 0;
  for (const name of [...vocabulary.household.map((e) => e.name), ...CORE_TERMS]) {
    const key = name.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    if (length + name.length + 2 > MAX_HINT_CHARS) break;
    words.push(name);
    length += name.length + 2;
  }
  // Phrased as a sentence in Swedish: the prompt is decoder context, so it also
  // steers language and casing, not just vocabulary.
  return `Inköpslista på svenska: ${words.join(', ')}.`;
}

// --- 2. LLM correction candidates -----------------------------------------

const MAX_CORRECTION_HINTS = 8;

// For each word in the raw transcript that is not itself a known product but
// does sound like one the household buys, what it might have been. Keeping the
// list this narrow is the point: the model is only ever shown names that are a
// plausible rewrite of something actually said, so it has nothing off-topic to
// copy into the answer.
export function correctionHints(raw, vocabulary = EMPTY_VOCABULARY) {
  const hints = [];
  const seen = new Set();
  for (const word of String(raw || '').toLowerCase().split(/[^\p{L}\p{N}]+/u)) {
    if (!word || word.length < 3 || seen.has(word)) continue;
    seen.add(word);
    if (vocabulary.has(word)) continue;
    const candidates = nearestProducts(word, vocabulary, 2);
    if (candidates.length) hints.push({ word, candidates: candidates.map((c) => c.name) });
    if (hints.length >= MAX_CORRECTION_HINTS) break;
  }
  return hints;
}

// --- 3. deterministic non-product rescue -----------------------------------

export function isNonProduct(name) {
  const words = vocabKey(name).split(/\s+/).filter(Boolean);
  if (!words.length) return true;
  // EVERY word has to be a non-product for the name to be one. A compound with
  // a real noun in it ("Fryst broccoli", "Lite grädde") is still a product —
  // but a phrase made only of filler ("det där", "tack så mycket") is not, and
  // speech recognition emits those as whole "items" more often than single
  // words.
  return words.every((w) => NON_PRODUCT_WORDS.has(w));
}

// Given a name we know is not a product, the product it was most likely misheard
// from — or null to drop it. Safe by construction: it only ever runs on words
// that cannot be bought, so there is no real item to clobber.
export function rescueNonProduct(name, vocabulary = EMPTY_VOCABULARY) {
  // Only a single word can be a misheard product. A multi-word filler phrase is
  // speech recognition inventing text, not mangling a word — there is nothing
  // to recover, so drop it rather than guess a product out of noise.
  if (/\s/.test(vocabKey(name))) return null;
  const [best] = nearestProducts(name, vocabulary, 1);
  return best ? best.name : null;
}
