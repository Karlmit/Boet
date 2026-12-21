package se.jabba.boet.ui.recipes

import se.jabba.boet.ui.QuickTab
import se.jabba.boet.ui.QuickTabs
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.activity.compose.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import se.jabba.boet.R
import se.jabba.boet.data.Repository
import se.jabba.boet.data.local.ListEntity
import se.jabba.boet.data.local.RecipeEntity
import se.jabba.boet.data.remote.RecipeJson
import se.jabba.boet.ui.list.ListsDrawer
import se.jabba.boet.ui.theme.*
import se.jabba.boet.util.resolveImageUrl

private data class RecipeGroup(val id: String?, val name: String, val recipes: List<RecipeEntity>) {
    val key get() = id ?: " uncategorized"
}

private data class RecipeCell(val recipe: RecipeEntity, val group: RecipeGroup)

// Both columns get a heading on a shared row so the photos stay aligned.
private fun List<RecipeCell>.headingAt(index: Int): String? {
    val left = index - index % 2
    val group = this[left].group
    val right = getOrNull(left + 1)
    if (right != null && right.group.key != group.key) return this[index].group.name
    return if (index == left && (left == 0 || this[left - 1].group.key != group.key)) group.name else null
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun RecipesScreen(
    onSelectTab: (QuickTab) -> Unit,
    repo: Repository,
    lists: List<ListEntity>,
    currentListId: String?,
    onOpenRecipe: (String) -> Unit,
    onCreate: () -> Unit,
    onAiCreate: () -> Unit,
    onUrlCreate: () -> Unit,
    onSelectList: (String) -> Unit,
    onManageLists: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenTimer: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val recipes by remember(repo) { repo.recipes() }.collectAsState(initial = emptyList())
    val typeOptions by remember(repo) { repo.recipeCategories("type") }.collectAsState(initial = emptyList())
    val countryOptions by remember(repo) { repo.recipeCategories("country") }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var addMenuOpen by remember { mutableStateOf(false) }
    var filterMenuOpen by remember { mutableStateOf(false) }
    // "type" | "country" — which axis groups the cards below and which
    // catalogue the filter list underneath shows.
    var filterMode by rememberSaveable { mutableStateOf("type") }
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val activeOptions = if (filterMode == "type") typeOptions else countryOptions
    val uncategorizedLabel = stringResource(R.string.recipes_uncategorized)

    var search by rememberSaveable { mutableStateOf<String?>(null) }
    val query = search.orEmpty().trim()
    BackHandler(enabled = search != null && !drawerState.isOpen) { search = null }
    // Search the entire library, independent of the current browsing filter.
    val results = remember(recipes, query, search != null) {
        if (search == null) emptyList() else recipes
            .filter { it.name.contains(query, ignoreCase = true) }
            .sortedWith(compareBy<RecipeEntity> { !it.name.startsWith(query, ignoreCase = true) }
                .thenBy { it.name.lowercase() })
    }
    val groups = remember(recipes, activeOptions, filterMode, uncategorizedLabel) {
        val byId = activeOptions.associateBy { it.id }
        val grouped = recipes.groupBy { recipe ->
            val id = if (filterMode == "type") recipe.typeCategoryId else recipe.countryCategoryId
            id?.takeIf { it in byId }
        }
        val named = grouped.entries.mapNotNull { (catId, list) ->
            if (catId == null) null
            else byId[catId]?.let { RecipeGroup(catId, it.name, list.sortedBy { r -> r.name.lowercase() }) }
        }.sortedBy { it.name.lowercase() }
        val uncategorized = grouped[null].orEmpty()
        if (uncategorized.isEmpty()) named
        else named + RecipeGroup(null, uncategorizedLabel, uncategorized.sortedBy { it.name.lowercase() })
    }

    val selected = groups.find { it.key == selectedKey }
    val visibleGroups = selected?.let { listOf(it) } ?: groups
    val empty = if (search != null) results.isEmpty() else groups.isEmpty()
    if (filterMenuOpen) {
        ModalBottomSheet(onDismissRequest = { filterMenuOpen = false }, containerColor = WarmWhite) {
            Text(stringResource(R.string.recipe_browse_categories), style = BoetType.headline,
                modifier = Modifier.padding(start = 20.dp, bottom = 12.dp))
            TabRow(selectedTabIndex = if (filterMode == "type") 0 else 1,
                containerColor = WarmWhite, contentColor = MossDeep) {
                for (mode in listOf("type", "country")) {
                    Tab(
                        selected = filterMode == mode,
                        onClick = {
                            if (filterMode != mode) selectedKey = null
                            filterMode = mode
                        },
                        text = { Text(stringResource(if (mode == "type") R.string.recipe_type else R.string.recipe_country)) },
                    )
                }
            }
            key(filterMode) {
                LazyColumn {
                    item {
                        CategoryOption(stringResource(R.string.recipes_filter_all), recipes.size, selected == null) {
                            selectedKey = null
                            filterMenuOpen = false
                        }
                    }
                    items(groups, key = { it.key }) { group ->
                        CategoryOption(group.name, group.recipes.size, selected == group) {
                            selectedKey = group.key
                            filterMenuOpen = false
                        }
                    }
                }
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen, // open only via the hamburger; no edge-swipe
        drawerContent = {
            ListsDrawer(
                lists = lists,
                currentId = currentListId ?: "",
                onSelect = { scope.launch { drawerState.close() }; onSelectList(it) },
                onManage = { scope.launch { drawerState.close() }; onManageLists() },
                onRecipes = { scope.launch { drawerState.close() } },
                onTimer = { scope.launch { drawerState.close() }; onOpenTimer() },
                onDiscover = { scope.launch { drawerState.close() }; onOpenDiscover() },
                onCalendar = { scope.launch { drawerState.close() }; onOpenCalendar() },
                onSettings = { scope.launch { drawerState.close() }; onOpenSettings() },
            )
        },
    ) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = WarmWhite),
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.lists_title), tint = Charcoal)
                        }
                    },
                    title = {
                        if (search == null) {
                            Text(stringResource(R.string.recipes_title), style = BoetType.headline)
                        } else {
                            val focus = remember { FocusRequester() }
                            val manager = LocalFocusManager.current
                            TextField(
                                value = search.orEmpty(),
                                onValueChange = { search = it },
                                singleLine = true,
                                textStyle = BoetType.body,
                                placeholder = { Text(stringResource(R.string.recipe_discover_search_hint)) },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { manager.clearFocus() }),
                                shape = RoundedCornerShape(18.dp),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Stone.copy(alpha = 0.55f),
                                    unfocusedContainerColor = Stone.copy(alpha = 0.55f),
                                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                                ),
                                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                            )
                            LaunchedEffect(Unit) { focus.requestFocus() }
                        }
                    },
                    actions = {
                        if (search == null) {
                            TextButton(onClick = { filterMenuOpen = true }) {
                                Icon(Icons.Default.FilterList, null, modifier = Modifier.size(18.dp), tint = MossDeep)
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.recipe_browse_categories), color = MossDeep)
                            }
                        }
                        IconButton(onClick = { search = if (search == null) "" else null }) {
                            if (search == null) Icon(Icons.Default.Search, stringResource(R.string.recipe_discover_search_btn))
                            else Icon(Icons.Default.Close, stringResource(R.string.close))
                        }
                    },
                )
                QuickTabs(QuickTab.Recipes, onSelectTab)
            }
        },
        floatingActionButton = {
            if (search == null) Box {
                FloatingActionButton(
                    onClick = { addMenuOpen = true },
                    containerColor = MossDeep, contentColor = WarmWhite,
                ) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.recipe_new))
                }
                DropdownMenu(
                    expanded = addMenuOpen,
                    onDismissRequest = { addMenuOpen = false },
                    containerColor = WarmWhite,
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.recipe_create_ai), color = Charcoal) },
                        onClick = { addMenuOpen = false; onAiCreate() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.recipe_create_url), color = Charcoal) },
                        onClick = { addMenuOpen = false; onUrlCreate() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.recipe_create_manual), color = Charcoal) },
                        onClick = { addMenuOpen = false; onCreate() },
                    )
                }
            }
        },
    ) { padding ->
        if (empty) {
            Box(Modifier.fillMaxSize().padding(padding).imePadding().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(if (query.isNotEmpty()) R.string.search_empty else R.string.recipes_empty),
                    style = BoetType.body, color = CharcoalMuted)
            }
        } else if (search != null) {
            key(query) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize().padding(padding).imePadding(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(results, key = { it.id }) { recipe ->
                        RecipeCard(recipe, repo.serverUrl(), onClick = { onOpenRecipe(recipe.id) })
                    }
                }
            }
        } else key(filterMode, selectedKey) {
            val cells = remember(visibleGroups) {
                visibleGroups.flatMap { group -> group.recipes.map { RecipeCell(it, group) } }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (selected != null) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionTitle(selected.name, Modifier.weight(1f))
                            IconButton(onClick = { selectedKey = null }) {
                                Icon(Icons.Default.Close, stringResource(R.string.recipes_filter_all), tint = MossDeep)
                            }
                        }
                    }
                }
                itemsIndexed(cells, key = { _, cell -> cell.recipe.id }) { index, cell ->
                    val heading = if (selected == null) cells.headingAt(index) else null
                    val rowHasHeading = selected == null && cells.headingAt(index - index % 2) != null
                    Column {
                        if (rowHasHeading) {
                            SectionTitle(heading.orEmpty(), Modifier.padding(bottom = 6.dp))
                        }
                        RecipeCard(cell.recipe, repo.serverUrl(), onClick = { onOpenRecipe(cell.recipe.id) })
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun CategoryOption(name: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = if (selected) BoetType.title else BoetType.body,
            color = if (selected) MossDeep else Charcoal, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Default.Check, null, tint = MossDeep, modifier = Modifier.padding(end = 12.dp))
        Text(count.toString(), style = BoetType.body, color = CharcoalMuted)
    }
}

@Composable
private fun SectionTitle(name: String, modifier: Modifier) {
    Text(
        name, style = BoetType.title, color = MossDeep, fontWeight = FontWeight.Bold,
        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier,
    )
}

@Composable
private fun RecipeCard(recipe: RecipeEntity, serverUrl: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // Cheap peek at aiStatus for the in-progress/error badge — the grid otherwise
    // only needs the denormalized name/image columns, but this field is small.
    val aiStatus = remember(recipe.data) { RecipeJson.decode(recipe.data).aiStatus }
    Surface(
        color = WarmWhite,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Stone),
        modifier = modifier.fillMaxWidth().clickable { onClick() },
    ) {
        Column {
            Box(
                Modifier.fillMaxWidth().height(96.dp)
                    .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                    .background(Leaf),
                contentAlignment = Alignment.Center,
            ) {
                if (recipe.image != null) {
                    AsyncImage(
                        model = resolveImageUrl(serverUrl, recipe.image),
                        contentDescription = recipe.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(Icons.Default.Restaurant, contentDescription = null, tint = MossDeep)
                }
                if (aiStatus == "error") {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(999.dp), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = stringResource(R.string.recipe_ai_status_error_badge), tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(6.dp).size(16.dp))
                    }
                } else if (aiStatus != null && aiStatus != "done" && aiStatus != "degraded") {
                    Surface(color = WarmWhite, shape = RoundedCornerShape(999.dp), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                        CircularProgressIndicator(modifier = Modifier.padding(6.dp).size(16.dp), strokeWidth = 2.dp, color = MossDeep)
                    }
                }
            }
            Text(
                recipe.name.ifBlank { stringResource(R.string.recipes_title) },
                style = BoetType.title, color = Charcoal,
                minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
            )
        }
    }
}
