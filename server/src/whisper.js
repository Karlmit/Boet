// Thin client for a local speech-to-text sidecar (faster-whisper-server, an
// OpenAI Whisper-API-compatible container) — see docker-compose.yml's
// `faster-whisper` service. Used by the kitchen display's voice-add flow
// (routes/voice.js): the tablet is too slow to run on-device speech
// recognition, or even a normal record-transcript/review/confirm round trip,
// so it just records a clip and ships the raw audio here. Runs on the user's
// own Unraid box next to ollama/translate, keeping the "no third-party cloud"
// promise (PRODUCT.md). Disabled (returns null) unless WHISPER_URL is set.

const WHISPER_URL = (process.env.WHISPER_URL || '').replace(/\/$/, '');
// Must be a full "repo/name" Hugging Face model id — faster-whisper's built-in
// short names (large-v3, large-v2, ...) don't include a "turbo" entry, so the
// bare string "large-v3-turbo" 400s. Keep this in sync with the
// faster-whisper-server container's own WHISPER__MODEL env (docker-compose.yml)
// — override via env if you point WHISPER_URL at a container running a
// different model.
const WHISPER_MODEL = process.env.WHISPER_MODEL || 'deepdml/faster-whisper-large-v3-turbo-ct2';
// Household is Swedish-first; pinning the language skips language-detection
// overhead and avoids the model guessing wrong on a short/noisy kitchen clip.
const WHISPER_LANGUAGE = process.env.WHISPER_LANGUAGE || 'sv';
// CPU inference of a short voice-add clip should be quick, but give it room.
const WHISPER_TIMEOUT_MS = parseInt(process.env.WHISPER_TIMEOUT_MS || '30000', 10);

export const EXT_BY_CONTENT_TYPE = {
  'audio/wav': 'wav', 'audio/x-wav': 'wav', 'audio/wave': 'wav',
  'audio/webm': 'webm', 'audio/ogg': 'ogg', 'audio/mpeg': 'mp3',
  'audio/mp4': 'm4a', 'audio/aac': 'aac',
};

export const whisperEnabled = () => Boolean(WHISPER_URL);

// Whisper's own reference decoder (openai-whisper's transcribe.py) uses these
// exact thresholds to flag a decoded segment as silence or a failed/looping
// decode rather than real speech — a short or silent kitchen-tablet clip (the
// user just tapping record/stop) reliably hits these with faster-whisper too,
// and without filtering it, the model hallucinates a fixed phrase from its
// training data (observed: it deterministically returns the same fake grocery
// list, e.g. "Citron, Grädde, Torrjäst, Pepsi, Cola", for near-silent input —
// classic Whisper hallucination-on-silence, not a real transcription).
// Silero VAD: drop non-speech audio before decoding. A voice-add clip is one or
// two words with the tablet's room noise around them, which is precisely the
// input Whisper invents text for; VAD is the single most effective mitigation.
// Env-gated so it can be turned off without a rebuild if the sidecar rejects the
// field.
const WHISPER_VAD_FILTER = (process.env.WHISPER_VAD_FILTER || 'true') !== 'false';
// Whether to send the grocery-vocabulary decoder hint at all (see
// grocery-vocab.js). It biases a mis-heard word towards a real product, but it
// is also decoder context the model *can* parrot on a clip with no clear speech
// — so it is a lever, not a constant.
const WHISPER_PROMPT_ENABLED = (process.env.WHISPER_PROMPT || 'true') !== 'false';

const NO_SPEECH_PROB_THRESHOLD = 0.6;
const LOGPROB_THRESHOLD = -1.0;
const COMPRESSION_RATIO_THRESHOLD = 2.4;

// Whisper's training data is full of subtitle tracks, so when a clip is too
// short or too quiet to decode it doesn't return nothing — it returns a stock
// phrase it saw thousands of times ("Det där.", "Tack för att du tittade!",
// "Undertexter av …"). Observed: a clip of the single word "Jordnötter" came
// back as "Det där." These are never a shopping list, and per-segment confidence
// doesn't always flag them, so a transcript that is nothing but one of these is
// treated as a failed transcription — the caller then reports "didn't catch
// that" instead of putting invented text on the list.
const HALLUCINATION_PHRASES = new Set([
  'det där', 'den där', 'det är det', 'det var det', 'såja', 'så där',
  'tack', 'tack så mycket', 'tack ska du ha', 'tack för mig',
  'tack för att du tittade', 'tack för att ni tittade',
  'tack för att du lyssnade', 'tack för att ni lyssnade',
  'tack till våra sponsorer', 'trevlig helg', 'god natt', 'hej', 'hej hej',
  'hej då', 'hejdå', 'ja', 'nej', 'jaha', 'okej', 'aha', 'mm', 'hmm', 'mhm',
  'thank you', 'thanks for watching', 'thank you for watching', 'bye',
  'you', 'the', 'so', 'yeah', 'okay',
]);

// Same idea, but for the openers of the subtitle-credit family, whose tail
// varies ("Undertexter av Stefan …", "Textning av …", "Svensk text av …").
const HALLUCINATION_PREFIXES = [
  'undertexter', 'undertextning', 'textning av', 'svensk text',
  'översättning av', 'subtitles by', 'subtitling by', 'amara.org',
];

function normalizeTranscript(text) {
  return String(text || '')
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\s.]+/gu, ' ')
    .replace(/[.]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

// Whole-transcript match only: a real add says a product, so "Tack, och lite
// gurka" is never rejected — only a transcript that is nothing but the artifact.
export function isLikelyHallucination(text) {
  const t = normalizeTranscript(text);
  if (!t) return true;
  if (HALLUCINATION_PHRASES.has(t)) return true;
  return HALLUCINATION_PREFIXES.some((p) => t.startsWith(p));
}

function isJunkSegment(seg) {
  const noSpeechProb = seg?.no_speech_prob ?? 0;
  const avgLogprob = seg?.avg_logprob ?? 0;
  const compressionRatio = seg?.compression_ratio ?? 0;
  // Silence: the model itself thinks there's likely no speech AND isn't
  // confident in the text it emitted anyway.
  if (noSpeechProb > NO_SPEECH_PROB_THRESHOLD && avgLogprob < LOGPROB_THRESHOLD) return true;
  // Hallucinated/looping decode: low-confidence text that's also repetitive.
  if (compressionRatio > COMPRESSION_RATIO_THRESHOLD && avgLogprob < LOGPROB_THRESHOLD) return true;
  return false;
}

// Transcribe one audio clip. `prompt` is decoder context (see grocery-vocab.js's
// speechHint) — a short Swedish grocery word list that biases Whisper towards
// real product names, so a mumbled "gurka" comes back as "gurka" instead of a
// similar-sounding everyday word like "bruka". Returns the transcript string, or
// null on any failure (unset URL, timeout, non-2xx, empty reply, or — after
// filtering — nothing left but silence/hallucinated segments) so callers can
// fail the request clearly rather than silently adding fake items.
export async function whisperTranscribe(buffer, contentType = 'audio/wav', { prompt } = {}) {
  if (!WHISPER_URL) return null;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), WHISPER_TIMEOUT_MS);
  try {
    const ext = EXT_BY_CONTENT_TYPE[contentType] || 'wav';
    const form = new FormData();
    form.append('file', new Blob([buffer], { type: contentType }), `clip.${ext}`);
    form.append('model', WHISPER_MODEL);
    form.append('language', WHISPER_LANGUAGE);
    // verbose_json exposes per-segment no_speech_prob/avg_logprob/
    // compression_ratio so we can drop silence/hallucinated segments below —
    // plain "json" only returns the raw (unfiltered) text.
    form.append('response_format', 'verbose_json');
    // OpenAI-compatible `prompt` -> faster-whisper's initial_prompt. Servers
    // that don't support it ignore the extra field, so this is safe to always
    // send. Whisper truncates it to ~224 tokens; speechHint() budgets for that.
    if (prompt && WHISPER_PROMPT_ENABLED) form.append('prompt', prompt);
    if (WHISPER_VAD_FILTER) form.append('vad_filter', 'true');
    // No temperature fallback: the fallback rungs are what turn a hard clip into
    // a confidently-decoded stock phrase rather than a failure we can detect.
    form.append('temperature', '0');
    const res = await fetch(`${WHISPER_URL}/v1/audio/transcriptions`, {
      method: 'POST',
      body: form,
      signal: controller.signal,
    });
    if (!res.ok) {
      console.warn(`[boet] whisper ${res.status}: ${(await res.text()).slice(0, 200)}`);
      return null;
    }
    const data = await res.json();
    const segments = Array.isArray(data?.segments) ? data.segments : null;
    // Fall back to the plain text field if the sidecar doesn't return
    // segments (older/different server) — same behavior as before.
    if (!segments) return rejectIfHallucinated((data?.text || '').trim());
    const text = segments
      .filter((seg) => !isJunkSegment(seg))
      .map((seg) => seg.text || '')
      .join('')
      .trim();
    return rejectIfHallucinated(text);
  } catch (e) {
    console.warn(`[boet] whisper request failed: ${e?.message || e}`);
    return null;
  } finally {
    clearTimeout(timer);
  }
}

function rejectIfHallucinated(text) {
  if (!text) return null;
  if (isLikelyHallucination(text)) {
    console.warn(`[boet] whisper: discarding "${text}" — stock phrase, not speech`);
    return null;
  }
  return text;
}
