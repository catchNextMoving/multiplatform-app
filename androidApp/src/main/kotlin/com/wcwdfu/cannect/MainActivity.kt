package com.wcwdfu.cannect

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.wcwdfu.cannect.core.ApiConfig
import com.wcwdfu.cannect.core.AppServices

class MainActivity : ComponentActivity() {
    private lateinit var model: CannectModel
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = CannectModel(AndroidPlatformServices(applicationContext)) as T
        })[CannectModel::class.java]
        model.platform.attach(this)
        acceptCallback(intent)
        setContent {
            val dark by model.services.darkTheme.collectAsState()
            SideEffect {
                WindowInsetsControllerCompat(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            App(model.services)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptCallback(intent)
    }

    private fun acceptCallback(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            model.platform.authCallbacks.value = intent.dataString
            intent.data = null
        }
    }

    override fun onDestroy() {
        model.platform.detach(this)
        super.onDestroy()
    }
}

class CannectModel(val platform: AndroidPlatformServices) : ViewModel() {
    val services = AppServices(ApiConfig(BuildConfig.API_BASE_URL, isDebug = BuildConfig.DEBUG), platform)
    override fun onCleared() { services.close() }
}
