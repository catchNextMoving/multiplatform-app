package com.wcwdfu.cannect.core.ui

import androidx.compose.runtime.Composable

// iOS has no system back button. Shared screens provide explicit back controls.
@Composable
actual fun AppBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit
