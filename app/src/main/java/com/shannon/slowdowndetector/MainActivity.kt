package com.shannon.slowdowndetector

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.shannon.slowdowndetector.ui.SlowdownApp
import com.shannon.slowdowndetector.ui.theme.SlowdownTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SlowdownTheme {
                SlowdownApp()
            }
        }
    }
}
