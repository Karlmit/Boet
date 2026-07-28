package se.jabba.boet.data.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import se.jabba.boet.data.local.CalendarSlotEntity
import se.jabba.boet.data.local.CategoryEntity
import se.jabba.boet.data.local.FavoriteEntity
import se.jabba.boet.data.local.ItemEntity
import se.jabba.boet.data.local.ListEntity
import se.jabba.boet.data.local.RecipeCategoryEntity
import se.jabba.boet.data.local.RecipeEntity

@Serializable
data class MemberDto(val id: String, val name: String)

@Serializable
data class ListDto(
    val id: String,
    val name: String,
    val kind: String = "grocery",
    val icon: String? = null,
    val position: Int = 0,
    val archived: Boolean = false,
    val sortPrompt: String? = null,
    val bgImageUrl: String? = null,
    val bgBlur: Int = 0,
    val bgOverlay: Int = 0,
    val updatedAt: String? = null,
) {
    fun toEntity() = ListEntity(id, name, kind, icon, position, archived, sortPrompt, bgImageUrl, bgBlur, bgOverlay, updatedAt)
}

@Serializable
data class CategoryDto(
    val id: String,
    val listId: String,
    val name: String,
    val icon: String? = null,
    val position: Int = 0,
) {
    fun toEntity() = CategoryEntity(id, listId, name, icon, position)
}

@Serializable
data class ItemDto(
    val id: String,
    val listId: String,
    val categoryId: String? = null,
    val name: String,
    val quantity: String? = null,
    val note: String? = null,
    val checked: Boolean = false,
    val position: Int = 0,
    val addedBy: String? = null,
    val modifiedBy: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
) {
    fun toEntity() = ItemEntity(id, listId, categoryId, name, quantity, note, checked, position, addedBy, modifiedBy, createdAt, updatedAt)
}

@Serializable
data class FavoriteDto(
    val id: String,
    val name: String,
    val categoryName: String? = null,
    val position: Int = 0,
    val updatedAt: String? = null,
) {
    fun toEntity() = FavoriteEntity(id, name, categoryName, position, updatedAt)
}

// A category reference as embedded on a recipe row ({id,name}, see server
// serialize.js recipeRow) — only the id is kept on RecipeEntity (see its own
// comment); the name here is just what the server denormalized for display,
// discarded once toEntity() runs since RecipeCategoryEntity (synced separately
// via bootstrap/WebSocket) is the source of truth for names in the UI layer.
@Serializable
data class RecipeCategoryRefDto(val id: String, val name: String)

// A recipe as it travels over the wire and is mirrored in Room. `name` and
// `image` are server-derived from the document for cheap grid rendering; `data`
// is the canonical recipe document (see RecipeDoc) and is stored verbatim as a
// JSON string so the Room mirror is a single row regardless of recipe size.
@Serializable
data class RecipeDto(
    val id: String,
    val name: String = "",
    val image: String? = null,
    val typeCategory: RecipeCategoryRefDto? = null,
    val countryCategory: RecipeCategoryRefDto? = null,
    val categoryStatus: String? = null,
    val position: Int = 0,
    val selected: Boolean = false,
    val data: JsonObject = JsonObject(emptyMap()),
    val createdAt: String? = null,
    val updatedAt: String? = null,
) {
    fun toEntity() = RecipeEntity(
        id, name, image, typeCategory?.id, countryCategory?.id, categoryStatus,
        position, selected, data.toString(), createdAt, updatedAt,
    )
}

// Recipe category catalogue entry (see server routes/recipe-categories.js).
@Serializable
data class RecipeCategoryDto(
    val id: String,
    val kind: String,
    val name: String,
) {
    fun toEntity() = RecipeCategoryEntity(id, kind, name)
}

// Weekly meal-plan calendar slot (see server routes/calendar.js). One recipe
// occupies at most one weekday at a time; targetDate is the concrete next
// calendar date the server computed for that weekday, always a plain
// YYYY-MM-DD string.
@Serializable
data class CalendarRecipeRefDto(val id: String, val name: String, val image: String? = null)

@Serializable
data class CalendarSlotDto(val weekday: Int, val targetDate: String, val recipe: CalendarRecipeRefDto) {
    fun toEntity() = CalendarSlotEntity(weekday, recipe.id, recipe.name, recipe.image, targetDate)
}

// The recipe document (the JSONB `data` blob). A Boet-flavoured, camelCase
// simplification of the Mealie format. Ingredients carry a stable `id` so steps
// can reference them (ingredientRefs) for inline amounts; steps may carry a
// timer. The editor (manual create) and the AI parser both produce this shape,
// and the detail view renders it.
@Serializable
data class RecipeDoc(
    val name: String = "",
    val description: String? = null,
    val image: String? = null,
    val servings: Double? = null,
    val totalTime: String? = null,
    val sourceUrl: String? = null,
    // Set when the recipe was imported from a source that has a companion video
    // (currently: TheMealDB via Discover). Rendered as a "watch on YouTube" link.
    val youtubeUrl: String? = null,
    // Set when the recipe was imported from an Instagram Reel share/URL.
    // Rendered as a "view on Instagram" link (InstagramLinkRow).
    val instagramUrl: String? = null,
    val ingredients: List<RecipeIngredient> = emptyList(),
    val steps: List<RecipeStep> = emptyList(),
    // Set only while an async AI parse (POST /recipes/parse-async) is in flight or
    // just finished: "queued" | "fetching_caption" | "checking_caption" |
    // "downloading_video" | "analyzing_video" | "parsing_cloud" | "parsing_local" |
    // "fallback_local" | "translating" | "degraded" | "done" | "error" | null (a
    // manually created/edited recipe, or an AI recipe from before this field
    // existed). "degraded" means the AI couldn't structure the ingredients and the
    // raw pasted text was used as-is. The fetching_caption/checking_caption/
    // downloading_video/analyzing_video statuses are specific to Instagram Reel
    // imports (routes/instagram.js).
    val aiStatus: String? = null,
    val aiError: String? = null,
)

@Serializable
data class RecipeIngredient(
    val id: String,
    val quantity: Double? = null,
    val unit: String? = null,
    val food: String = "",
    val display: String = "",
    val note: String? = null,
    // Optional sub-recipe/tag grouping (e.g. "Marinad", "Sås", "Kryddpasta") — set
    // by the AI from context, a Mealie import's own ingredient groups, or manually
    // in the editor. An ingredient may belong to zero, one, or several tags; the
    // detail screen renders one heading per tag, listing every ingredient tagged
    // with it (so an ingredient can appear under more than one heading).
    val sections: List<String> = emptyList(),
)

@Serializable
data class RecipeStep(
    val id: String,
    val text: String = "",
    val ingredientRefs: List<String> = emptyList(),
    val timerSeconds: Int? = null,
    // Optional phase header shown above this step (e.g. "Gör såsen") — carried
    // through from a Mealie/schema.org source's own step title/section name, or
    // inferred by the AI for a natural break between recipe phases.
    val title: String? = null,
)

// Decode/encode the recipe document stored as a JSON string in RecipeEntity.data.
// Lenient on read so a document written by a newer client (extra fields) still
// loads on an older one.
object RecipeJson {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun decode(data: String): RecipeDoc =
        runCatching { json.decodeFromString(RecipeDoc.serializer(), data) }.getOrDefault(RecipeDoc())
}

@Serializable
data class AddItemsRequest(val items: List<ItemDto>, val addedBy: String? = null)

@Serializable
data class AutoSortResponse(val updated: Int = 0, val items: List<ItemDto> = emptyList())

@Serializable
data class LearnedDto(val key: String, val category: String)

@Serializable
data class BootstrapDto(
    val members: List<MemberDto> = emptyList(),
    val lists: List<ListDto> = emptyList(),
    val categories: List<CategoryDto> = emptyList(),
    val items: List<ItemDto> = emptyList(),
    val learned: List<LearnedDto> = emptyList(),
    val favorites: List<FavoriteDto> = emptyList(),
    val recipes: List<RecipeDto> = emptyList(),
    val recipeCategories: List<RecipeCategoryDto> = emptyList(),
    val calendarSlots: List<CalendarSlotDto> = emptyList(),
)

// Server-side voice cleaning (POST /api/voice/clean): the server cleans the raw
// transcript with the household's local LLM and returns ready-to-add items. The
// quantity string is already composed ("2", "1 kg") — same format the app uses.
@Serializable
data class VoiceCleanItem(val name: String, val quantity: String? = null, val category: String? = null)

@Serializable
data class VoiceCleanResponse(val items: List<VoiceCleanItem> = emptyList(), val engine: String? = null)

@Serializable
data class HistoryItem(val key: String, val name: String, val count: Int = 0, val lastAdded: String? = null)

// --- Discover (TheMealDB browse/search/import) --------------------------
// Read-only browse data from a third-party catalogue — no Room mirror, no
// offline sync; fetched live from the server's /api/discover/* endpoints.

@Serializable
data class MealSummary(val id: String, val name: String, val thumb: String? = null)

@Serializable
data class MealIngredientLine(val measure: String = "", val food: String = "")

@Serializable
data class MealDetail(
    val id: String,
    val name: String = "",
    val category: String? = null,
    val area: String? = null,
    val thumb: String? = null,
    val tags: List<String> = emptyList(),
    val youtube: String? = null,
    val instructions: String = "",
    val ingredients: List<MealIngredientLine> = emptyList(),
)

@Serializable
data class MealCategory(val name: String, val thumb: String? = null, val description: String? = null)

@Serializable
data class MealIngredientRef(val name: String, val description: String? = null)

@Serializable
data class PresenceMember(
    val memberId: String? = null,
    val name: String? = null,
    val status: String? = null,
    val listId: String? = null,
)
