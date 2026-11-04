package com.munshi_ai

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.seed.DataSeeder
import com.munshi_ai.ui.components.CenteredBox
import com.munshi_ai.ui.components.LoadingBox
import com.munshi_ai.ui.navigation.MunshiApp
import com.munshi_ai.ui.theme.MunshiTheme
import com.munshi_ai.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val repo = MunshiRepository.getInstance(this)

        setContent {
            var ready by remember { mutableStateOf(false) }
            var themeMode by remember { mutableStateOf(ThemeMode.SYSTEM) }

            // Existing behaviour: sample data is added once when the database is empty (see DataSeeder).
            // The pages are shown after that finishes, so they never load a half-filled database.
            LaunchedEffect(Unit) {
                val savedTheme = withContext(Dispatchers.IO) {
                    try {
                        DataSeeder.seedAll(repo)
                    } catch (e: Exception) {
                        Log.e("MainActivity", "Seeding sample data failed", e)
                    }
                    repo.settings.get("themeMode")
                }
                themeMode = ThemeMode.fromStorage(savedTheme)
                ready = true
            }

            MunshiTheme(themeMode = themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    if (ready) {
                        MunshiApp(
                            repo = repo,
                            themeMode = themeMode,
                            onThemeModeChange = { themeMode = it },
                        )
                    } else {
                        CenteredBox(Modifier.fillMaxSize()) { LoadingBox(message = "Opening your shop") }
                    }
                }
            }
        }
    }
}
