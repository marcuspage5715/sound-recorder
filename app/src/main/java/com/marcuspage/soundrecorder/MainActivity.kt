package com.marcuspage.soundrecorder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marcuspage.soundrecorder.ui.RecorderScreen
import com.marcuspage.soundrecorder.ui.RecorderViewModel
import com.marcuspage.soundrecorder.ui.theme.SoundRecorderTheme

/** The app's single activity; all UI is Compose. */
class MainActivity : ComponentActivity() {

    private val viewModel: RecorderViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            SoundRecorderTheme(themeMode = themeMode) {
                RecorderScreen(
                    viewModel = viewModel,
                    // Closes the task and drops it from recents. A running
                    // recording is unaffected: its service outlives the screen.
                    onExit = { finishAndRemoveTask() },
                )
            }
        }
    }
}
