package com.wcwdfu.cannect.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

val LocalLanguage = staticCompositionLocalOf { "ko" }
@Composable fun tr(ko: String, en: String): String = if (LocalLanguage.current == "en") en else ko
