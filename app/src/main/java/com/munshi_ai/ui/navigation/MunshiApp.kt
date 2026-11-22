package com.munshi_ai.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.ui.common.AppConfig
import com.munshi_ai.ui.common.LocalAppConfig
import com.munshi_ai.ui.screens.AiCommandScreen
import com.munshi_ai.ui.screens.analytics.AnalyticsHostScreen
import com.munshi_ai.ui.screens.analytics.rememberAnalyticsStore
import com.munshi_ai.ui.screens.CustomerDetailScreen
import com.munshi_ai.ui.screens.CustomerLedgerScreen
import com.munshi_ai.ui.screens.HomeScreen
import com.munshi_ai.ui.screens.InventoryScreen
import com.munshi_ai.ui.screens.PosCartState
import com.munshi_ai.ui.screens.PosScreen
import com.munshi_ai.ui.screens.ProductDetailScreen
import com.munshi_ai.ui.screens.ReportsScreen
import com.munshi_ai.ui.screens.SettingsScreen
import com.munshi_ai.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class TabItem(val key: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    TabItem(Routes.HOME, "Home", Icons.Filled.Home),
    TabItem(Routes.POS, "POS", Icons.Filled.ShoppingCart),
    TabItem(Routes.INVENTORY, "Inventory", Icons.AutoMirrored.Filled.List),
    TabItem(Routes.CUSTOMERS, "Customers", Icons.Filled.Person),
    TabItem(Routes.ASSISTANT, "AI", Icons.Filled.Star),
)

/**
 * The app shell: bottom navigation, shared shop settings (name, currency), the POS cart that survives
 * switching tabs, and the current page. Every page reads its data from [repo].
 */
@Composable
fun MunshiApp(
    repo: MunshiRepository,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
) {
    val nav = rememberSaveable(saver = AppNavigator.Saver) { AppNavigator() }
    val cart = remember { PosCartState() }
    val analyticsStore = rememberAnalyticsStore()
    val stateHolder = rememberSaveableStateHolder()
    var config by remember { mutableStateOf(AppConfig()) }
    var settingsVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(settingsVersion) {
        config = withContext(Dispatchers.IO) {
            AppConfig(
                shopName = repo.settings.getShopName().ifBlank { "MunshiAI" },
                symbol = repo.settings.getCurrency().symbol,
            )
        }
    }

    BackHandler(enabled = nav.canGoBack) { nav.pop() }

    CompositionLocalProvider(LocalAppConfig provides config) {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    val selected = nav.selectedTab()
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = selected == tab.key,
                            onClick = { nav.openTab(tab.key) },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            },
        ) { innerPadding ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding(),
            ) {
                val route = nav.current
                stateHolder.SaveableStateProvider(route.key + (route.arg?.toString() ?: "")) {
                    when (route.key) {
                        Routes.HOME -> HomeScreen(repo, nav)
                        Routes.POS -> PosScreen(repo, nav, cart)
                        Routes.INVENTORY -> InventoryScreen(repo, nav)
                        Routes.CUSTOMERS -> CustomerLedgerScreen(repo, nav)
                        Routes.ASSISTANT -> AiCommandScreen(repo, nav)
                        Routes.REPORTS -> ReportsScreen(repo, nav)
                        Routes.ANALYTICS -> AnalyticsHostScreen(repo, nav, analyticsStore)
                        Routes.SETTINGS -> SettingsScreen(
                            repo = repo,
                            nav = nav,
                            themeMode = themeMode,
                            onThemeModeChange = onThemeModeChange,
                            onSettingsSaved = { settingsVersion++ },
                        )
                        Routes.PRODUCT -> ProductDetailScreen(repo, route.arg ?: 0L, nav)
                        Routes.LEDGER -> CustomerDetailScreen(repo, route.arg ?: 0L, nav)
                        else -> HomeScreen(repo, nav)
                    }
                }
            }
        }
    }
}
