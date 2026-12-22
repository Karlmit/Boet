package se.jabba.boet.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import se.jabba.boet.R
import se.jabba.boet.ui.theme.*

internal enum class QuickTab(val label: Int) {
    List(R.string.quick_list), Recipes(R.string.recipes_title), Shop(R.string.shopping_mode)
}

@Composable
internal fun QuickTabs(active: QuickTab, onSelect: (QuickTab) -> Unit) {
    TabRow(
        selectedTabIndex = active.ordinal,
        containerColor = WarmWhite,
        contentColor = MossDeep,
    ) {
        QuickTab.values().forEach { tab ->
            if (tab == QuickTab.Shop) {
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                    FilledTonalButton(
                        onClick = { onSelect(tab) },
                        modifier = Modifier.padding(horizontal = 4.dp).heightIn(min = 38.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = MossDeep, contentColor = WarmWhite),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Default.ShoppingCart, null, tint = Leaf, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(tab.label))
                    }
                }
            } else Tab(
                selected = tab == active,
                onClick = { if (tab != active) onSelect(tab) },
                text = { Text(stringResource(tab.label)) },
                unselectedContentColor = CharcoalMuted,
            )
        }
    }
}
