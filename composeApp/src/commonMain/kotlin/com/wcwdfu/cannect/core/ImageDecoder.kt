package com.wcwdfu.cannect.core

import androidx.compose.ui.graphics.ImageBitmap

expect fun decodeSelectedImage(bytes: ByteArray): ImageBitmap?
