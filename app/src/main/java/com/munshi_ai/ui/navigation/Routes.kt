package com.munshi_ai.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue

object Routes {
    const val HOME = "home"
    const val POS = "pos"
    const val INVENTORY = "inventory"
    const val CUSTOMERS = "customers"
    const val ASSISTANT = "assistant"
    const val REPORTS = "reports"
    const val ANALYTICS = "analytics"
    const val SETTINGS = "settings"
    const val PRODUCT = "product"
    const val LEDGER = "ledger"

    /** Pages that have a button in the bottom bar. */
    val bottomBar = listOf(HOME, POS, INVENTORY, CUSTOMERS, ASSISTANT)
}

/** A page, plus the id it shows (product id or customer id) for detail pages. */
data class Route(val key: String, val arg: Long? = null)

/**
 * Tiny back stack. Switching tabs always puts Home underneath, so Back from any tab returns to Home.
 * Detail pages (product, ledger) and secondary pages (reports, settings) are pushed on top.
 */
class AppNavigator(initial: List<Route> = listOf(Route(Routes.HOME))) {
    var stack by mutableStateOf(initial)
        private set

    val current: Route get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    fun openTab(key: String) {
        stack = if (key == Routes.HOME) listOf(Route(Routes.HOME)) else listOf(Route(Routes.HOME), Route(key))
    }

    fun push(route: Route) {
        if (current != route) stack = stack + route
    }

    fun pop() {
        if (stack.size > 1) stack = stack.dropLast(1)
    }

    /** The bottom-bar tab that should look selected for the current page, or null if none. */
    fun selectedTab(): String? = when (current.key) {
        Routes.HOME, Routes.POS, Routes.INVENTORY, Routes.CUSTOMERS, Routes.ASSISTANT -> current.key
        Routes.PRODUCT -> Routes.INVENTORY
        Routes.LEDGER -> Routes.CUSTOMERS
        else -> null
    }

    companion object {
        val Saver: Saver<AppNavigator, List<String>> = Saver(
            save = { navigator -> ArrayList(navigator.stack.map { "${it.key}|${it.arg ?: ""}" }) },
            restore = { saved ->
                val routes = saved.map { entry ->
                    val parts = entry.split("|")
                    Route(parts[0], parts.getOrNull(1)?.toLongOrNull())
                }
                AppNavigator(if (routes.isEmpty()) listOf(Route(Routes.HOME)) else routes)
            },
        )
    }
}
