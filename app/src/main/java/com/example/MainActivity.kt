package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.VideoStudioScreen
import com.example.ui.theme.CinePulseTheme
import com.example.viewmodel.VideoStudioViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // Default to dark cinema studio theme while allowing instant light/dark toggle
            var isDarkTheme by rememberSaveable { mutableStateOf(true) }
            CinePulseTheme(darkTheme = isDarkTheme) {
                val studioViewModel: VideoStudioViewModel = viewModel()
                VideoStudioScreen(
                    viewModel = studioViewModel,
                    isDarkTheme = isDarkTheme,
                    onToggleTheme = { isDarkTheme = !isDarkTheme }
                )
            }
        }
    }
}
