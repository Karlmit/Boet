package se.jabba.boet.ui

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import se.jabba.boet.R
import se.jabba.boet.ui.theme.*

internal enum class QuickTab(val label: Int) {
    List(R.string.quick_list), Recipes(R.string.recipes_title), Shop(R.string.shopping_mode)
}

@Composable
internal fun QuickTabs(active: QuickTab, onSelect: (QuickTab) -> Unit) {
    val dark = active == QuickTab.Shop
    TabRow(
        selectedTabIndex = active.ordinal,
        containerColor = if (dark) NightBase else WarmWhite,
        contentColor = if (dark) Sage else MossDeep,
    ) {
        QuickTab.values().forEach { tab ->
            Tab(
                selected = tab == active,
                onClick = { if (tab != active) onSelect(tab) },
                text = { Text(stringResource(tab.label)) },
                unselectedContentColor = if (dark) WarmWhite else CharcoalMuted,
            )
        }
    }
}
