@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.wcwdfu.cannect.core

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.posix.memcpy
import kotlin.coroutines.resume

/** Implemented by the Swift app using Security, CryptoKit, PhotosUI, and UIKit. */
interface IOSNativeBridge {
    fun readSecureValue(key: String): String?
    fun writeSecureValue(key: String, value: String?): Boolean
    fun openExternalUrl(url: String): Boolean
    fun chooseImage(completion: (IOSPickedImage?) -> Unit)
    fun cancelImagePick()
    fun copyText(text: String)
    fun shareText(text: String)
    fun newLoginProof(): LoginProof?
}

class IOSPickedImage(val data: NSData, val name: String, val mimeType: String, val width: Int, val height: Int)

class IOSPlatformServices(private val bridge: IOSNativeBridge) : PlatformServices {
    override val store: KeyValueStore = object : KeyValueStore {
        override fun getString(key: String): String? = bridge.readSecureValue(key)
        override fun putString(key: String, value: String?) {
            check(bridge.writeSecureValue(key, value)) { "Secure storage is unavailable. Unlock the device and try again." }
        }
    }
    private val callbacks = MutableStateFlow<String?>(null)
    override val authCallbacks: StateFlow<String?> = callbacks

    fun receiveAuthCallback(url: String) { callbacks.value = url }
    override fun consumeAuthCallback() { callbacks.value = null }
    override fun openUrl(url: String): Boolean = bridge.openExternalUrl(url)
    override fun copyText(text: String) { bridge.copyText(text) }
    override fun shareText(text: String) { bridge.shareText(text) }
    override fun createLoginProof(): LoginProof = checkNotNull(bridge.newLoginProof()) { "Secure random generation failed." }

    override suspend fun pickImage(): SelectedImage? = suspendCancellableCoroutine { continuation ->
        bridge.chooseImage { selection ->
            if (continuation.isActive) {
                val image = selection?.takeIf {
                    it.mimeType in setOf("image/png", "image/jpeg") && it.data.length in 1uL..8_388_608uL &&
                        it.width > 0 && it.height > 0 && it.width.toLong() * it.height <= 16_000_000
                }?.let {
                    val bytes = ByteArray(it.data.length.toInt())
                    bytes.usePinned { pinned -> memcpy(pinned.addressOf(0), it.data.bytes, it.data.length) }
                    SelectedImage(it.name, it.mimeType, bytes, it.width, it.height)
                }
                continuation.resume(image)
            }
        }
        continuation.invokeOnCancellation { bridge.cancelImagePick() }
    }
}
