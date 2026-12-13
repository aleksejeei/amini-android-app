package com.aleksejeei.amini

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.aleksejeei.amini.presentation.navigation.AminiRoot
import com.aleksejeei.amini.presentation.theme.AminiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val application = application as? AminiApplication ?: return
        setContent {
            AminiTheme {
                AminiRoot(application.container)
            }
        }
    }
}
