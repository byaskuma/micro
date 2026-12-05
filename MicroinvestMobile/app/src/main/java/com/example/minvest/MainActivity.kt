package com.example.minvest

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = ConfigStore(this)
        setContent {
            MaterialTheme {
                var cfg by remember { mutableStateOf(store.load()) }
                var screen by remember { mutableStateOf(if (cfg.server.isBlank()) "settings" else "home") }
                val repo = remember(cfg) { Repo(cfg) }

                BackHandler(enabled = screen != "home") { screen = "home" }

                when (screen) {
                    "home" -> HomeScreen(cfg) { screen = it }
                    "settings" -> SettingsScreen(cfg, onSave = { store.save(it); cfg = it; screen = "home" }, back = { screen = "home" })
                    "revision" -> RevisionScreen(repo) { screen = "home" }
                    "receipt" -> ReceiptScreen(repo) { screen = "home" }
                    "inspect" -> InspectScreen(repo) { screen = "home" }
                }
            }
        }
    }
}
