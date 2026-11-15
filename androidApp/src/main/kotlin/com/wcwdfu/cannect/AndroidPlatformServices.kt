package com.wcwdfu.cannect

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.wcwdfu.cannect.core.*
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.lang.ref.WeakReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AndroidPlatformServices(private val context: Context) : PlatformServices {
    override val store: KeyValueStore = AndroidSecureStore(context)
    override val authCallbacks = MutableStateFlow<String?>(null)
    private var imageContinuation: CancellableContinuation<Uri?>? = null
    private var launchPicker: (() -> Unit)? = null
    private var attachedActivity: WeakReference<ComponentActivity>? = null
    private var attachmentToken: Any? = null
    private var pickerOwner: Any? = null
    private var awaitingPickerResult = false

    fun attach(activity: ComponentActivity) {
        val token = Any()
        attachedActivity = WeakReference(activity)
        attachmentToken = token
        val launcher = activity.registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (attachmentToken !== token) return@registerForActivityResult
            val continuation = imageContinuation
            imageContinuation = null
            awaitingPickerResult = false
            if (pickerOwner === token) continuation?.takeIf { it.isActive }?.resume(uri)
            pickerOwner = null
        }
        launchPicker = { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }

    fun detach(activity: ComponentActivity) {
        if (attachedActivity?.get() !== activity) return
        attachedActivity = null
        attachmentToken = null
        launchPicker = null
        imageContinuation?.cancel()
        imageContinuation = null
    }

    override suspend fun pickImage(): SelectedImage? {
        val picker = launchPicker ?: return null
        check(!awaitingPickerResult && imageContinuation == null) { "열려 있는 이미지 선택을 먼저 완료해 주세요." }
        val uri = suspendCancellableCoroutine<Uri?> { continuation ->
            imageContinuation = continuation
            pickerOwner = attachmentToken
            awaitingPickerResult = true
            continuation.invokeOnCancellation { if (imageContinuation === continuation) imageContinuation = null }
            try { picker() } catch (error: Exception) {
                if (imageContinuation === continuation) imageContinuation = null
                awaitingPickerResult = false
                pickerOwner = null
                continuation.resumeWithException(error)
            }
        } ?: return null
        return withContext(Dispatchers.IO) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 8 * 1024 * 1024) { "8MB 이하 이미지를 선택해 주세요." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outMimeType in setOf("image/png", "image/jpeg")) { "PNG 또는 JPEG 이미지만 사용할 수 있습니다." }
            require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 16_000_000) { "이미지는 1,600만 픽셀 이하여야 합니다." }
            SelectedImage(if (bounds.outMimeType == "image/png") "chart.png" else "chart.jpg", bounds.outMimeType, bytes, bounds.outWidth, bounds.outHeight)
        }
    }

    override fun openUrl(url: String): Boolean {
        val uri = Uri.parse(url)
        if (uri.scheme != "https" && uri.scheme != "mailto" && !(BuildConfig.DEBUG && uri.scheme == "http" && uri.host == "10.0.2.2")) return false
        return runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    override fun copyText(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Cannect", text))
    }

    override fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun createLoginProof(): LoginProof {
        fun random(): String = encode(ByteArray(32).also { SecureRandom().nextBytes(it) })
        val verifier = random()
        return LoginProof(verifier, encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))), random())
    }

    override fun consumeAuthCallback() { authCallbacks.value = null }
    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}

/** The Android Keystore key is non-exportable; only authenticated ciphertext is written to disk. */
private class AndroidSecureStore(context: Context) : KeyValueStore {
    private val prefs = context.getSharedPreferences("cannect_secure", Context.MODE_PRIVATE)
    private val alias = "cannect.storage.v1"

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    @Synchronized
    override fun getString(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            require(bytes.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
        }.getOrElse {
            prefs.edit().remove(key).apply()
            null
        }
    }

    @Synchronized
    override fun putString(key: String, value: String?) {
        if (value == null) {
            prefs.edit().remove(key).apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
        val bytes = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(key, Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
    }
}
