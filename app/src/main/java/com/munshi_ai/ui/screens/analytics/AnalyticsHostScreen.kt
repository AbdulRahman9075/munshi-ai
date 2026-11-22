package com.munshi_ai.ui.screens.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.ui.components.AppHeader
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.navigation.Route
import com.munshi_ai.ui.navigation.Routes
import kotlinx.coroutines.launch

/** The five analytics pages. Each one is a separate screen file. */
/** Advice tab commented */
enum class AnalyticsTab(val label: String) {
    OVERVIEW("Overview"),
    FORECAST("Sales forecast"),
    PERFORMANCE("Performance"),
    INVENTORY("Inventory"),
    ADVICE("Advice"),
}

/**
 * Home of the analytics pages: a header, a tab row and the selected page.
 * The numbers come from [AnalyticsStore] (which calls the /analytics backend); the store is created once for the app
 * session, so going to a product and coming back does not recalculate everything.
 */
@Composable
fun AnalyticsHostScreen(repo: MunshiRepository, nav: AppNavigator, store: AnalyticsStore) {
    var tabName by rememberSaveable { mutableStateOf(AnalyticsTab.OVERVIEW.name) }
    val tab = AnalyticsTab.valueOf(tabName)
    val stateHolder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableIntStateOf(0) }

    // Calculate when the page opens, unless the numbers are only a few minutes old.
    LaunchedEffect(Unit) { store.loadIfStale() }

    val refresh: () -> Unit = {
        scope.launch {
            refreshing++
            store.loadAll()
            refreshing--
        }
    }

    Column(Modifier.fillMaxSize()) {
        AppHeader(
            title = "Analytics",
            subtitle = "Forecasts, best sellers and stock advice",
            onBack = { nav.pop() },
            onAvatarClick = { nav.push(Route(Routes.SETTINGS)) },
            actions = {
                IconButton(onClick = refresh, enabled = refreshing == 0) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Recalculate analytics")
                }
            },
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(AnalyticsTab.entries.filter { it != AnalyticsTab.ADVICE }) { option ->
                FilterChip(
                    selected = option == tab,
                    onClick = { tabName = option.name },
                    label = { Text(option.label) },
                )
            }
        }
        Box(
            Modifier
                .weight(1f)
                .padding(top = 8.dp),
        ) {
            stateHolder.SaveableStateProvider(tab.name) {
                val openTab: (AnalyticsTab) -> Unit = { tabName = it.name }
                when (tab) {
                    AnalyticsTab.OVERVIEW -> AnalyticsOverviewScreen(nav, store, openTab, refresh)
                    AnalyticsTab.FORECAST -> SalesForecastScreen(repo, store, refresh)
                    AnalyticsTab.PERFORMANCE -> PerformanceScreen(nav, store, refresh)
                    AnalyticsTab.INVENTORY -> InventoryIntelligenceScreen(nav, store, refresh)
                    AnalyticsTab.ADVICE -> RecommendationsScreen(nav, store, openTab, refresh)
                }
            }
        }
    }
}
