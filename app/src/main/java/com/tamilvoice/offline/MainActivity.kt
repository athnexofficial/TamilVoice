package com.tamilvoice.offline

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.tamilvoice.offline.ui.MainViewModel
import com.tamilvoice.offline.ui.TamilVoiceScreen
import com.tamilvoice.offline.ui.theme.TamilVoiceTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TamilVoiceTheme {
                TamilVoiceScreen(viewModel = viewModel)
            }
        }
    }
}
