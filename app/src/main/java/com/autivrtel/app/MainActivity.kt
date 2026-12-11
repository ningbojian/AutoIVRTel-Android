package com.autivrtel.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.autivrtel.app.ui.AutoIvrScreen
import com.autivrtel.app.ui.AutoIvrTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AutoIvrTheme {
                AutoIvrScreen()
            }
        }
    }
}
