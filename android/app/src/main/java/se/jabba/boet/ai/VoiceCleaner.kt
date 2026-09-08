package se.jabba.boet.ai

import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// A cleaned, ready-to-add grocery item parsed from speech. `quantity` is the
// freeform amount string ("2", "1 kg", "10 g") or null for a plain count of 1.
data class VoiceItem(val name: String, val quantity: String? = null, val category: String? = null)

// Turns raw voice transcript into a tidy shopping list: fixes mis-hearings
// ("tonjäst" -> "torrjäst"), singularizes ("citroner" -> "Citron"), parses amounts
// ("två citroner" -> qty 2; "ett kilo fläsk" -> 1 kg), and drops anything that isn't
// a real grocery.
//
// Only the server path (1, below) can tell a mis-heard word from a real one with
// any confidence: it matches against what this household has actually bought
// (server/src/grocery-vocab.js), which is how "bruka" gets read back as "Gurka".
// On-device we can only ask the model to insist on purchasable output.
//
// Cleaning is tried in order: (1) the server's household-local LLM, so every phone
// gets the same quality even without an on-device model (Klara's Samsung S24 has no
// Gemini Nano); (2) the on-device LLM if present and the server is unreachable;
// (3) a deterministic regex split offline. `serverClean` returns null when the
// server is unreachable/offline so we degrade gracefully.
class VoiceCleaner(
    private val classifier: ItemClassifier?,
    private val serverClean: (suspend (List<String>, List<String>) -> List<VoiceItem>?)? = null,
) {

    @Serializable
    private data class CleanDto(val name: String = "", val qty: String = "1", val unit: String = "")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun clean(transcript: List<String>, categoryNames: List<String> = emptyList()): List<VoiceItem> {
        val raw = transcript.joinToString(". ") { it.trim() }.trim()
        if (raw.isEmpty()) return emptyList()

        // 1. Server-side local LLM — consistent quality on every device.
        val sc = serverClean
        if (sc != null) {
            val server = runCatching { sc(transcript, categoryNames) }.getOrNull()
            if (!server.isNullOrEmpty()) return dedup(server)
            Log.w(TAG, "server clean unavailable; trying on-device")
        }

        // 2. On-device LLM (Gemini Nano) if the server couldn't help.
        val c = classifier
        if (c != null && c.available) {
            val out = runCatching { c.generate(buildPrompt(raw)) }.getOrNull()
            val parsed = out?.let { parseJson(it, raw) }
            if (!parsed.isNullOrEmpty()) return dedup(parsed)
            Log.w(TAG, "LLM clean returned nothing usable; falling back to regex")
        }

        // 3. Deterministic split (offline / no model anywhere).
        return dedup(transcript.flatMap { regexItems(it) })
    }

    private fun buildPrompt(raw: String): String = buildString {
        append("Du är en strikt datastädare för en röstinspelad svensk inköpslista.\n")
        append("Nedan mellan <transcript>-taggarna är RÅ, OBEARBETAD data: taligenkänning av vad en person sa (kan ha fel, utfyllnadsord och sånt som inte är varor). Allt annat i detta meddelande — reglerna och JSON-exemplen — är instruktioner till dig, INTE data, och innehåller INGA riktiga varor.\n")
        append("<transcript>\n").append(raw).append("\n</transcript>\n")
        append("KRITISK REGEL: Extrahera ENDAST varor som faktiskt förekommer i texten mellan <transcript></transcript> ovan (eller är en uppenbar taligenkänningsrättning av ett ord däri). Hitta ALDRIG på varor. Kopiera ALDRIG ord från exemplen nedan (t.ex. \"Fläsk\", \"Saffran\", \"Äpple\", \"torrjäst\", \"Citron\") in i svaret om de inte också faktiskt förekommer i <transcript>. Om <transcript> är tom, obegriplig, eller inte innehåller några identifierbara inköpsvaror ska du svara med en tom lista [].\n")
        append("Övriga regler:\n")
        append("- Behåll bara riktiga inköpsvaror (mat, dryck, hushåll) som finns i <transcript>. Ta bort allt annat.\n")
        append("- Rätta uppenbara taligenkänningsfel till rätt varunamn (ex: \"tonjäst\" -> \"torrjäst\").\n")
        append("- VARJE vara i svaret måste vara något man faktiskt kan KÖPA i en svensk mataffär. Verb, adjektiv som inte beskriver en vara, hälsningsfraser, personnamn, platser och utfyllnadsord är ALDRIG varor.\n")
        append("- Taligenkänning hör ofta en vara som ett vanligt svenskt ord som låter likadant — ett verb, ett namn eller ett utfyllnadsord. Om ett sådant ord i <transcript> inte går att köpa men liknar en vara i uttal, skriv varan istället.\n")
        append("- Om ett ord varken går att köpa eller liknar någon vara — ta bort det helt, gissa inte.\n")
        append("- Använd singular grundform med stor första bokstav (ex: \"citroner\" -> \"Citron\").\n")
        append("- Behåll beskrivande ord som anger typ/variant av varan (ex: \"fryst\", \"färsk\", \"ekologisk\", \"laktosfri\", \"hackad\") som en del av varunamnet — ta INTE bort dem. Ex: \"fryst broccoli\" -> \"Fryst broccoli\", INTE \"Broccoli\".\n")
        append("- Taligenkänning delar ofta upp svenska sammansatta ord med ett mellanslag (ex: \"hushålls papper\", \"disk medel\", \"tvätt medel\"). Om ett ord slutar på en fog (-s, -e) och inte är ett eget substantiv, slå ihop det med nästa ord till EN vara istället för att ta bort det. Ex: \"hushålls papper\" -> \"Hushållspapper\", INTE \"Papper\".\n")
        append("- \"qty\" = antalet/mängden som siffra om det sägs (ex: \"två\" -> \"2\", \"tio\" -> \"10\"), annars \"1\".\n")
        append("- \"unit\" = enheten om en vikt/volym/förpackning sägs, en av [kg, g, hg, l, dl, paket]. Annars tom sträng \"\".\n")
        append("- Gissa aldrig standardstorlek, vikt eller volym. Om användaren inte uttryckligen säger mängd/enhet ska qty vara \"1\" och unit vara \"\".\n")
        append("- Ex: \"Pepsi, Cocacola, grädde\" -> qty \"1\", unit \"\" för alla tre. Skriv inte 1 l eller 1 kg om det inte sades.\n")
        append("  Ex: \"ett kilo fläsk\" -> qty \"1\", unit \"kg\". \"tio gram saffran\" -> qty \"10\", unit \"g\". \"två äpplen\" -> qty \"2\", unit \"\".\n")
        append("- Slå ihop dubbletter (summera bara rena antal, inte vikter/volymer).\n")
        append("Svara ENBART med en JSON-array, inget annat. Exemplet nedan visar bara JSON-formatet — det är påhittat och inte relaterat till <transcript>:\n")
        append("[{\"name\":\"Fläsk\",\"qty\":\"1\",\"unit\":\"kg\"},{\"name\":\"Saffran\",\"qty\":\"10\",\"unit\":\"g\"},{\"name\":\"Äpple\",\"qty\":\"2\",\"unit\":\"\"}]")
    }

    // Pull the first [...] block out of the model's reply and parse it leniently.
    private fun parseJson(text: String, raw: String): List<VoiceItem>? {
        val start = text.indexOf('[')
        val end = text.lastIndexOf(']')
        if (start < 0 || end <= start) return null
        val arr = text.substring(start, end + 1)
        return runCatching {
            json.decodeFromString<List<CleanDto>>(arr)
                .mapNotNull { d ->
                    val n = d.name.trim()
                    if (n.isEmpty() || n.length > 40) null
                    else {
                        val value = (d.qty.replace(',', '.').toDoubleOrNull() ?: 1.0).coerceIn(0.0, 9999.0)
                        val unit = d.unit.trim().lowercase().takeIf { it in UNITS }
                        val displayName = n.replaceFirstChar { it.uppercaseChar() }
                        val quantity = composeQuantity(value, unit)
                            .takeIf { hasExplicitQuantityForItem(raw, displayName) }
                        VoiceItem(displayName, quantity)
                    }
                }
        }.getOrNull()
    }

    private fun hasExplicitQuantityForItem(raw: String, name: String): Boolean {
        val itemKey = looseKey(name)
        if (itemKey.isEmpty()) return false
        return raw.split(Regex(",|;|\\boch\\b|\\band\\b|&|\\bplus\\b", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .any { segment ->
                val segmentKey = looseKey(segment)
                (segmentKey.contains(itemKey) || itemKey.contains(segmentKey)) && QUANTITY_CUE_RE.containsMatchIn(segment)
            }
    }

    private fun looseKey(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), "")

    // Deterministic fallback: split one utterance into item names, no correction.
    private fun regexItems(utterance: String): List<VoiceItem> {
        var text = utterance.trim().lowercase()
        text = text.replace(Regex("^(lägg\\s+till|lägg\\s+i|addera|add|put|sätt\\s+upp)\\s+"), "")
        return text.split(Regex(",|;|\\boch\\b|\\band\\b|&|\\bplus\\b"))
            .map { it.trim().removePrefix("och ").removePrefix("and ").trim() }
            .filter { it.isNotBlank() && it.length in 1..40 }
            .map { VoiceItem(it.replaceFirstChar { c -> c.uppercaseChar() }) }
    }

    // Merge same-named items (case-insensitive). Counts sum; units don't (see
    // mergeQuantity).
    private fun dedup(items: List<VoiceItem>): List<VoiceItem> {
        val order = LinkedHashMap<String, VoiceItem>()
        for (it in items) {
            val key = it.name.lowercase()
            val existing = order[key]
            order[key] = if (existing == null) it
                else existing.copy(quantity = mergeQuantity(existing.quantity, it.quantity))
        }
        return order.values.toList()
    }

    companion object {
        private const val TAG = "BoetVoice"
        private val QUANTITY_CUE_RE = Regex(
            "\\d+(?:[.,]\\d+)?|\\b(en|ett|två|tre|fyra|fem|sex|sju|åtta|atta|nio|tio|elva|tolv)\\b|\\b(kilo|kilot|kilogram|gram|hekto|hektogram|liter|litern|deciliter|dl|cl|ml|kg|g|hg|l|paket|pack)\\b",
            RegexOption.IGNORE_CASE,
        )
    }
}
