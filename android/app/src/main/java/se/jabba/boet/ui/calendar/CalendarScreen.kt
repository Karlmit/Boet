package se.jabba.boet.ui.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import se.jabba.boet.R
import se.jabba.boet.data.Repository
import se.jabba.boet.data.local.CalendarSlotEntity
import se.jabba.boet.data.local.ListEntity
import se.jabba.boet.ui.list.ListsDrawer
import se.jabba.boet.ui.recipes.weekdayStringRes
import se.jabba.boet.ui.theme.*
import se.jabba.boet.util.resolveImageUrl

// Weekly meal-plan calendar: one row per weekday (Monday..Sunday), showing
// whichever recipe is currently assigned to it (or an empty state). Hosts the
// SAME drawer (hamburger, not a back arrow) as the shopping list / recipe book /
// Discover, so switching between them never requires backing out first — see
// the comment on ListsDrawer in ui/list/ListScreen.kt.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    repo: Repository,
    lists: List<ListEntity>,
    currentListId: String?,
    onSelectList: (String) -> Unit,
    onManageLists: () -> Unit,
    onOpenRecipes: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenTimer: () -> Unit,
    onOpenSettings: () -> Unit,
    onRecipe: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val slots by repo.calendarSlots().collectAsState(initial = emptyList())
    val slotsByWeekday = remember(slots) { slots.associateBy { it.weekday } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen, // open only via the hamburger; no edge-swipe
        drawerContent = {
            ListsDrawer(
                lists = lists,
                currentId = currentListId ?: "",
                onSelect = { scope.launch { drawerState.close() }; onSelectList(it) },
                onManage = { scope.launch { drawerState.close() }; onManageLists() },
                onRecipes = { scope.launch { drawerState.close() }; onOpenRecipes() },
                onTimer = { scope.launch { drawerState.close() }; onOpenTimer() },
                onDiscover = { scope.launch { drawerState.close() }; onOpenDiscover() },
                onCalendar = { scope.launch { drawerState.close() } },
                onSettings = { scope.launch { drawerState.close() }; onOpenSettings() },
            )
        },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = WarmWhite),
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.lists_title), tint = Charcoal)
                        }
                    },
                    title = { Text(stringResource(R.string.calendar_title), style = BoetType.headline) },
                )
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(weekdayStringRes.indices.toList(), key = { it }) { weekday ->
                    CalendarDayRow(
                        weekday = weekday,
                        slot = slotsByWeekday[weekday],
                        serverUrl = repo.serverUrl(),
                        onOpenRecipe = onRecipe,
                        onRemove = { scope.launch { repo.clearCalendarDay(weekday) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun CalendarDayRow(
    weekday: Int,
    slot: CalendarSlotEntity?,
    serverUrl: String,
    onOpenRecipe: (String) -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        color = WarmWhite,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Stone),
        modifier = Modifier.fillMaxWidth().let {
            if (slot != null) it.clickable { onOpenRecipe(slot.recipeId) } else it
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(12.dp),
        ) {
            Text(
                stringResource(weekdayStringRes[weekday]),
                style = BoetType.title, color = MossDeep,
                modifier = Modifier.width(96.dp),
            )
            if (slot != null) {
                Box(
                    Modifier.size(44.dp).background(Leaf, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (slot.recipeImage != null) {
                        AsyncImage(
                            model = resolveImageUrl(serverUrl, slot.recipeImage),
                            contentDescription = slot.recipeName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(Icons.Default.Restaurant, contentDescription = null, tint = MossDeep)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    slot.recipeName.ifBlank { stringResource(R.string.recipes_title) },
                    style = BoetType.body, color = Charcoal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onRemove) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.recipe_remove_from_calendar), tint = CharcoalMuted)
                }
            } else {
                Text(
                    stringResource(R.string.calendar_empty),
                    style = BoetType.body, color = CharcoalMuted,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
