package com.wcwdfu.cannect.core

import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock

data class ApiConfig(
    val baseUrl: String,
    val webBaseUrl: String = "https://catchnexttrading.com",
    val isDebug: Boolean = false,
) {
    init {
        require(baseUrl.startsWith("https://") || (isDebug && baseUrl.startsWith("http://10.0.2.2:")))
        require(!baseUrl.contains('?') && !baseUrl.contains('#') && !baseUrl.contains('@'))
    }
}

interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}

class MemoryStore : KeyValueStore {
    private val values = mutableMapOf<String, String>()
    override fun getString(key: String): String? = values[key]
    override fun putString(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
}

data class SelectedImage(val name: String, val mimeType: String, val bytes: ByteArray, val width: Int, val height: Int)
data class UploadPart(val fieldName: String, val fileName: String, val mimeType: String, val bytes: ByteArray)
data class LoginProof(val verifier: String, val challenge: String, val state: String)

interface PlatformServices {
    val store: KeyValueStore
    val authCallbacks: StateFlow<String?>
    suspend fun pickImage(): SelectedImage?
    fun openUrl(url: String): Boolean
    fun copyText(text: String)
    fun shareText(text: String)
    fun createLoginProof(): LoginProof
    fun consumeAuthCallback()
}

class AppServices(val config: ApiConfig, val platform: PlatformServices, client: HttpClient? = null) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val api = ApiClient(config, platform.store, client)
    val session = SessionManager(api, platform, config, scope)
    private val mutableLanguage = MutableStateFlow(normalizeLanguage(platform.store.getString("language")))
    val language: StateFlow<String> = mutableLanguage.asStateFlow()
    private val mutableDarkTheme = MutableStateFlow(platform.store.getString("theme") != "light")
    val darkTheme: StateFlow<Boolean> = mutableDarkTheme.asStateFlow()

    fun setLanguage(value: String) {
        val normalized = normalizeLanguage(value)
        platform.store.putString("language", normalized)
        mutableLanguage.value = normalized
    }

    fun setDarkTheme(value: Boolean) {
        platform.store.putString("theme", if (value) "dark" else "light")
        mutableDarkTheme.value = value
    }

    fun close() {
        scope.cancel()
        api.close()
    }

    private fun normalizeLanguage(value: String?): String = if (value == "en") "en" else "ko"
}

fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

internal expect fun platformHttpClient(): HttpClient
