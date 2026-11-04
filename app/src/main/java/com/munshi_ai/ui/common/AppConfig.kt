package com.munshi_ai.ui.common

import androidx.compose.runtime.compositionLocalOf

/** Shop name and currency symbol, read once from AppSetting by the app shell and shared with every screen. */
data class AppConfig(
    val shopName: String = "MunshiAI",
    val symbol: String = "Rs",
)

val LocalAppConfig = compositionLocalOf { AppConfig() }
