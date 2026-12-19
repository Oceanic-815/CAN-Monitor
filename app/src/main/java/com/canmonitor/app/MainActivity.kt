package com.canmonitor.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.canmonitor.app.ui.Console

class MainActivity : ComponentActivity() {
    private val model by viewModels<MonitorModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent { Console(model) }
    }
    override fun onStart() {
        super.onStart()
        model.foreground()
    }
    override fun onStop() {
        if (!isChangingConfigurations) model.background()
        super.onStop()
    }
}
