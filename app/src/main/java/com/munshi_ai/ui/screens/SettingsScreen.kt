package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.compose.runtime.mutableStateMapOf
import com.munshi_ai.experimental.ExperimentalOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.repository.RepoResult
import com.munshi_ai.ui.components.AppHeader
import com.munshi_ai.ui.components.ChipKind
import com.munshi_ai.ui.components.LoadingBox
import com.munshi_ai.ui.components.NoticeCard
import com.munshi_ai.ui.components.SearchField
import com.munshi_ai.ui.components.SectionHeader
import com.munshi_ai.ui.components.SurfaceCard
import com.munshi_ai.ui.components.TextInput
import com.munshi_ai.ui.navigation.AppNavigator
import com.munshi_ai.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val KEY_SHOP_NAME = "shopName"
private const val KEY_SHOP_NAME_URDU = "shopNameUrdu"
private const val KEY_SHOP_ADDRESS = "shopAddress"
private const val KEY_SHOP_PHONE = "shopPhone"
private const val KEY_RECEIPT_HEADER = "receiptHeader"
private const val KEY_RECEIPT_FOOTER = "receiptFooter"
private const val KEY_THEME_MODE = "themeMode"

private val PHONE_PATTERN = Regex("[+0-9][0-9\\- ]{6,19}")

private enum class SettingsSection(val title: String, val keywords: String) {
    SHOP("Shop profile", "shop name urdu address phone contact"),
    CURRENCY("Currency", "currency code symbol rupee pkr money"),
    RECEIPT("Receipt", "receipt header footer message print"),
    APPEARANCE("Appearance", "theme dark light system mode display"),
    EXPERIMENTAL("Experimental", "experimental ai model v4 baskets customers refund exchange undo prices quotes cash credit reversal"),
    ABOUT("About", "about version offline data storage"),
}

private class SettingsForm(values: Map<String, String>) {
    val experiments = mutableStateMapOf<String, Boolean>().apply {
        ExperimentalOptions.all.forEach { put(it.key, values[it.key] == "true") }
    }
    var shopName by mutableStateOf(values[KEY_SHOP_NAME] ?: "")
    var shopNameUrdu by mutableStateOf(values[KEY_SHOP_NAME_URDU] ?: "")
    var shopAddress by mutableStateOf(values[KEY_SHOP_ADDRESS] ?: "")
    var shopPhone by mutableStateOf(values[KEY_SHOP_PHONE] ?: "")
    var receiptHeader by mutableStateOf(values[KEY_RECEIPT_HEADER] ?: "")
    var receiptFooter by mutableStateOf(values[KEY_RECEIPT_FOOTER] ?: "")
    var currencyCode by mutableStateOf(values["currencyCode"] ?: "PKR")
    var currencySymbol by mutableStateOf(values["currencySymbol"] ?: "Rs")
}

/**
 * Global app settings, opened from the avatar on every page. Everything is read from and saved to the
 * AppSetting table through SettingsRepository; there is no second place where settings are stored.
 */
@Composable
fun SettingsScreen(
    repo: MunshiRepository,
    nav: AppNavigator,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onSettingsSaved: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var form by remember { mutableStateOf<SettingsForm?>(null) }
    var saved by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var query by rememberSaveable { mutableStateOf("") }
    var phoneError by remember { mutableStateOf<String?>(null) }
    var codeError by remember { mutableStateOf<String?>(null) }
    var symbolError by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var experimentalTab by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val all = withContext(Dispatchers.IO) { repo.settings.getAll() }
        saved = all
        form = SettingsForm(all)
    }

    val version = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    fun visible(section: SettingsSection): Boolean {
        if ((section == SettingsSection.EXPERIMENTAL) != experimentalTab) return false
        val q = query.trim().lowercase()
        return q.isEmpty() || section.title.lowercase().contains(q) || section.keywords.contains(q)
    }

    fun save(current: SettingsForm) {
        var valid = true
        phoneError = null
        codeError = null
        symbolError = null
        if (current.shopPhone.isNotBlank() && !PHONE_PATTERN.matches(current.shopPhone.trim())) {
            phoneError = "Enter a valid phone number"
            valid = false
        }
        if (!Regex("[A-Za-z]{3}").matches(current.currencyCode.trim())) {
            codeError = "Use 3 letters, e.g. PKR"
            valid = false
        }
        if (current.currencySymbol.isBlank()) {
            symbolError = "Enter a symbol, e.g. Rs"
            valid = false
        }
        if (!valid) {
            message = null
            problem = "Please fix the highlighted fields."
            return
        }
        scope.launch {
            saving = true
            problem = null
            message = null
            val failures = ArrayList<String>()
            withContext(Dispatchers.IO) {
                val textKeys = listOf(
                    KEY_SHOP_NAME to current.shopName.trim(),
                    KEY_SHOP_NAME_URDU to current.shopNameUrdu.trim(),
                    KEY_SHOP_ADDRESS to current.shopAddress.trim(),
                    KEY_SHOP_PHONE to current.shopPhone.trim(),
                    KEY_RECEIPT_HEADER to current.receiptHeader.trim(),
                    KEY_RECEIPT_FOOTER to current.receiptFooter.trim(),
                ) + current.experiments.map { it.key to it.value.toString() }
                for ((key, value) in textKeys) {
                    // Empty values are stored as empty text; AppSetting.value cannot be NULL.
                    if ((saved[key] ?: "") != value) {
                        val result = repo.settings.set(key, value)
                        if (result is RepoResult.Failure) failures += result.message
                    }
                }
                val code = current.currencyCode.trim().uppercase()
                val symbol = current.currencySymbol.trim()
                if ((saved["currencyCode"] ?: "PKR") != code || (saved["currencySymbol"] ?: "Rs") != symbol) {
                    val result = repo.settings.setCurrency(code, symbol)
                    if (result is RepoResult.Failure) failures += result.message
                }
            }
            val latest = withContext(Dispatchers.IO) { repo.settings.getAll() }
            saved = latest
            form = SettingsForm(latest)
            saving = false
            if (failures.isEmpty()) {
                message = "Settings saved."
            } else {
                problem = failures.joinToString("\n")
            }
            onSettingsSaved()
        }
    }

    Column(Modifier.fillMaxSize()) {
        AppHeader(title = "Settings", subtitle = "Shop, currency, receipts and appearance", onBack = { nav.pop() })
        val current = form
        if (current == null) {
            LoadingBox()
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !experimentalTab, onClick = { experimentalTab = false }, label = { Text("General") })
                        FilterChip(selected = experimentalTab, onClick = { experimentalTab = true }, label = { Text("Experimental") })
                    }
                }
                item { SearchField(query, { query = it }, "Search settings") }
                if (message != null) {
                    item { NoticeCard(message = message ?: "", kind = ChipKind.SUCCESS) }
                }
                if (problem != null) {
                    item { NoticeCard(message = problem ?: "", title = "Not saved", kind = ChipKind.ERROR) }
                }
                if (visible(SettingsSection.EXPERIMENTAL)) {
                    item {
                        SurfaceCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                SectionHeader("Experimental", subtitle = "Optional assistant features. Save changes to apply.")
                                ExperimentalOptions.all.forEach { feature ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(feature.title, style = MaterialTheme.typography.titleSmall)
                                            Text(feature.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Switch(
                                            checked = current.experiments[feature.key] == true,
                                            onCheckedChange = { current.experiments[feature.key] = it },
                                            enabled = !saving && (feature.key == ExperimentalOptions.MODEL || current.experiments[ExperimentalOptions.MODEL] == true),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (visible(SettingsSection.SHOP)) {
                    item {
                        SurfaceCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SectionHeader("Shop profile", subtitle = "Shown on receipts and at the top of the app")
                                TextInput(current.shopName, { current.shopName = it }, "Shop name")
                                TextInput(current.shopNameUrdu, { current.shopNameUrdu = it }, "Shop name in Urdu (optional)")
                                TextInput(current.shopAddress, { current.shopAddress = it }, "Address (optional)")
                                TextInput(
                                    current.shopPhone,
                                    { current.shopPhone = it; phoneError = null },
                                    "Phone (optional)",
                                    error = phoneError,
                                    keyboardType = KeyboardType.Phone,
                                )
                            }
                        }
                    }
                }
                if (visible(SettingsSection.CURRENCY)) {
                    item {
                        SurfaceCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SectionHeader("Currency", subtitle = "One currency for the whole app")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextInput(
                                        current.currencyCode,
                                        { current.currencyCode = it.uppercase(); codeError = null },
                                        "Code",
                                        error = codeError,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextInput(
                                        current.currencySymbol,
                                        { current.currencySymbol = it; symbolError = null },
                                        "Symbol",
                                        error = symbolError,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Text(
                                    "Amounts are not converted. The currency cannot be changed once sales have been recorded.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (visible(SettingsSection.RECEIPT)) {
                    item {
                        SurfaceCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SectionHeader("Receipt", subtitle = "Text printed above and below the items")
                                TextInput(current.receiptHeader, { current.receiptHeader = it }, "Receipt header (optional)", singleLine = false, minLines = 2)
                                TextInput(current.receiptFooter, { current.receiptFooter = it }, "Receipt footer (optional)", singleLine = false, minLines = 2)
                            }
                        }
                    }
                }
                if (visible(SettingsSection.APPEARANCE)) {
                    item {
                        SurfaceCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SectionHeader("Appearance", subtitle = "Applied immediately")
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(ThemeMode.entries.toList()) { mode ->
                                        FilterChip(
                                            selected = mode == themeMode,
                                            onClick = {
                                                onThemeModeChange(mode)
                                                scope.launch {
                                                    withContext(Dispatchers.IO) { repo.settings.set(KEY_THEME_MODE, mode.storageValue) }
                                                }
                                            },
                                            label = { Text(mode.label) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (visible(SettingsSection.ABOUT)) {
                    item {
                        SurfaceCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                SectionHeader("About")
                                Text("MunshiAI" + if (version.isNotEmpty()) " · version $version" else "", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Works offline. Your products, customers and sales are stored on this phone only.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (SettingsSection.entries.none { visible(it) }) {
                    item {
                        Text(
                            "No setting matches \"$query\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Button(
                        onClick = { save(current) },
                        enabled = !saving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                    ) { Text(if (saving) "Saving..." else "Save changes") }
                }
            }
        }
    }
}
