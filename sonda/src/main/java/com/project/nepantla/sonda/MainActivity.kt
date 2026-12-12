package com.project.nepantla.sonda

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.project.nepantla.sonda.ui.AppSonda
import com.project.nepantla.sonda.ui.TemaSonda

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TemaSonda { AppSonda() }
        }
    }
}
