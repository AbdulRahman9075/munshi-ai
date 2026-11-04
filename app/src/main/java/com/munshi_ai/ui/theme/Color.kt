package com.munshi_ai.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** One brand colour (teal), neutral surfaces, and reserved semantic colours (see design.md). */
internal val LightColors = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3F0EB),
    onPrimaryContainer = Color(0xFF053B36),
    secondary = Color(0xFF4263EB),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE6EBFF),
    onSecondaryContainer = Color(0xFF1B2F8C),
    tertiary = Color(0xFFB45309),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFEBD1),
    onTertiaryContainer = Color(0xFF5A2A00),
    error = Color(0xFFC62828),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE0DC),
    onErrorContainer = Color(0xFF5F1410),
    background = Color(0xFFF5F7FB),
    onBackground = Color(0xFF172B4D),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF172B4D),
    surfaceVariant = Color(0xFFEBEFF5),
    onSurfaceVariant = Color(0xFF55657E),
    outline = Color(0xFF8795AB),
    outlineVariant = Color(0xFFDCE3EE),
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFF4FD1C0),
    onPrimary = Color(0xFF00332E),
    primaryContainer = Color(0xFF0B4F49),
    onPrimaryContainer = Color(0xFFBDEFE8),
    secondary = Color(0xFF9DB0FF),
    onSecondary = Color(0xFF0E1E6B),
    secondaryContainer = Color(0xFF273A9C),
    onSecondaryContainer = Color(0xFFDCE3FF),
    tertiary = Color(0xFFFFB866),
    onTertiary = Color(0xFF4A2300),
    tertiaryContainer = Color(0xFF6B3400),
    onTertiaryContainer = Color(0xFFFFE2C2),
    error = Color(0xFFFF9A91),
    onError = Color(0xFF540E0A),
    errorContainer = Color(0xFF7A1F19),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0F1720),
    onBackground = Color(0xFFE6EDF5),
    surface = Color(0xFF17212C),
    onSurface = Color(0xFFE6EDF5),
    surfaceVariant = Color(0xFF212D3A),
    onSurfaceVariant = Color(0xFFA5B4C8),
    outline = Color(0xFF74859B),
    outlineVariant = Color(0xFF2E3C4C),
)

/** Success / warning / info colours. Always shown together with a text label, never as the only cue. */
@Immutable
data class ExtraColors(
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
)

internal val LightExtraColors = ExtraColors(
    success = Color(0xFF15803D),
    successContainer = Color(0xFFDDF5E5),
    onSuccessContainer = Color(0xFF0B4B24),
    warning = Color(0xFFB45309),
    warningContainer = Color(0xFFFFEBD1),
    onWarningContainer = Color(0xFF5A2A00),
    info = Color(0xFF2563EB),
    infoContainer = Color(0xFFE2ECFF),
    onInfoContainer = Color(0xFF12337D),
)

internal val DarkExtraColors = ExtraColors(
    success = Color(0xFF6EE7A0),
    successContainer = Color(0xFF14532D),
    onSuccessContainer = Color(0xFFC9F5D8),
    warning = Color(0xFFFFB866),
    warningContainer = Color(0xFF6B3400),
    onWarningContainer = Color(0xFFFFE2C2),
    info = Color(0xFF93B4FF),
    infoContainer = Color(0xFF1E3A8A),
    onInfoContainer = Color(0xFFD6E3FF),
)

internal val LocalExtraColors = staticCompositionLocalOf { LightExtraColors }
