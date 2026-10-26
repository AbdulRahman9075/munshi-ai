
package com.munshi_ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.data.seed.DataSeeder
import com.munshi_ai.ui.screens.AiPromptScreen
import com.munshi_ai.ui.screens.HomeScreen
import com.munshi_ai.ui.screens.InventoryScreen
import com.munshi_ai.ui.screens.PosScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val db = MunshiRepository.getInstance(this)

        lifecycleScope.launch(Dispatchers.IO) {
            DataSeeder.seedAll(db)
        }

        setContent {
            var current by remember { mutableStateOf("Home") }

            Scaffold(
                bottomBar = {
                    NavigationBar {
                        listOf("Home", "POS", "Inventory", "AI Prompt").forEach { page ->
                            NavigationBarItem(
                                selected = current == page,
                                onClick = { current = page },
                                icon = {
                                    Text(
                                        when (page) {
                                            "Home" -> "⌂"
                                            "POS" -> "＋"
                                            "Inventory" -> "▤"
                                            else -> "✦"
                                        }
                                    )
                                },
                                label = { Text(page) }
                            )
                        }
                    }
                }
            ) { padding ->
                Surface(
                    modifier = Modifier.padding(padding)
                ) {
                    when (current) {
                        "Home" -> HomeScreen(
                            db,
                            onNavigate = { current = it }
                        )
                        "POS" -> PosScreen(db)
                        "Inventory" -> InventoryScreen(db)
                        else -> AiPromptScreen(db)
                    }
                }
            }
        }
    }
}
