package app.yejian.english

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.yejian.english.ui.AppRoot
import app.yejian.english.ui.theme.YejianTheme

class MainActivity : ComponentActivity() {
    private val state: AppState by viewModels()
    override fun onStop() {
        if (state.game.pendingCount() > 0) state.retryGameSave()
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark by state.dark.collectAsState()
            YejianTheme(dark ?: isSystemInDarkTheme()) { AppRoot(state) }
        }
    }
}
