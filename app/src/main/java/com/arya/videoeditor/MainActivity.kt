package com.arya.videoeditor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import com.arya.videoeditor.ui.EditorScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFB8F36B),
                    onPrimary = Color(0xFF17210A),
                    secondary = Color(0xFFB8F36B),
                    background = Color(0xFF10110F),
                    surface = Color(0xFF1B1D19),
                    surfaceVariant = Color(0xFF292C26),
                    onSurface = Color(0xFFF2F3EE),
                    onSurfaceVariant = Color(0xFFAEB3A7)
                )
            ) {
                EditorScreen()
            }
        }
    }
}
