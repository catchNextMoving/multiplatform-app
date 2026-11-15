@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.wcwdfu.cannect

import androidx.compose.ui.window.ComposeUIViewController
import com.wcwdfu.cannect.core.ApiConfig
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.IOSNativeBridge
import com.wcwdfu.cannect.core.IOSPlatformServices
import platform.UIKit.UIViewController

/** The SwiftUI owner retains one host so cookies, login state, and services survive view updates. */
class IOSAppHost(bridge: IOSNativeBridge) {
    private val platform = IOSPlatformServices(bridge)
    private val services = AppServices(ApiConfig("https://catchnexttrading.com"), platform)

    fun makeViewController(): UIViewController = ComposeUIViewController { App(services) }
    fun handleAuthCallback(url: String) { platform.receiveAuthCallback(url) }
    fun close() { services.close() }
}

fun MainViewController(host: IOSAppHost): UIViewController = host.makeViewController()
