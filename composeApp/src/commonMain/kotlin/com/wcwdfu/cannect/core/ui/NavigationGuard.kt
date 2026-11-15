package com.wcwdfu.cannect.core.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*

/** Holds navigation intent until the user confirms leaving an active draft or request. */
class NavigationGuardState {
    private data class Guard(val enabled: () -> Boolean, val title: () -> String, val message: () -> String)
    internal data class Pending(val title: String, val message: String, val action: () -> Unit)
    private val guards = linkedMapOf<Any, Guard>()
    private var revision by mutableIntStateOf(0)
    internal var pending by mutableStateOf<Pending?>(null)
        private set

    internal fun register(key: Any, enabled: () -> Boolean, title: () -> String, message: () -> String) {
        guards[key] = Guard(enabled, title, message)
        revision++
    }

    internal fun unregister(key: Any) {
        guards.remove(key)
        revision++
    }

    internal fun hasActiveGuards(): Boolean {
        revision // Subscribe the host to additions and removals as well as each condition's snapshot state.
        return guards.values.any { it.enabled() }
    }

    fun navigate(action: () -> Unit) {
        if (pending != null) return
        val guard = guards.values.lastOrNull { it.enabled() }
        if (guard == null) action() else pending = Pending(guard.title(), guard.message(), action)
    }

    internal fun cancel() { pending = null }
    internal fun confirm() {
        val action = pending?.action ?: return
        pending = null
        action()
    }

    internal fun completeIfSafe() { if (pending != null && !hasActiveGuards()) confirm() }
}

val LocalNavigationGuard = staticCompositionLocalOf<NavigationGuardState?> { null }

/** Use a state-reading condition so a successful save disables the guard immediately, before recomposition. */
@Composable
fun LeaveGuard(enabled: () -> Boolean, title: String? = null, message: String? = null) {
    val guard = LocalNavigationGuard.current ?: return
    val key = remember { Any() }
    val condition = rememberUpdatedState(enabled)
    val currentTitle = rememberUpdatedState(title ?: tr("작성 중인 내용이 있습니다", "You have unsaved changes"))
    val currentMessage = rememberUpdatedState(message ?: tr("이동하면 저장하지 않은 내용이 사라집니다. 이동할까요?", "Leaving will discard your unsaved changes. Continue?"))
    DisposableEffect(guard, key) {
        guard.register(key, { condition.value() }, { currentTitle.value }, { currentMessage.value })
        onDispose { guard.unregister(key) }
    }
}

@Composable
fun LeaveGuard(enabled: Boolean, title: String? = null, message: String? = null) {
    val current = rememberUpdatedState(enabled)
    LeaveGuard(enabled = { current.value }, title = title, message = message)
}

@Composable
fun rememberLeaveNavigation(): ((() -> Unit) -> Unit) {
    val guard = LocalNavigationGuard.current
    return remember(guard) { { action -> if (guard == null) action() else guard.navigate(action) } }
}

@Composable
fun NavigationGuardDialog(state: NavigationGuardState) {
    val pending = state.pending ?: return
    val active = state.hasActiveGuards()
    LaunchedEffect(pending, active) { state.completeIfSafe() }
    if (active) AlertDialog(onDismissRequest = state::cancel,
        title = { Text(pending.title) }, text = { Text(pending.message) },
        confirmButton = { TextButton(onClick = state::confirm) { Text(tr("이동", "Leave")) } },
        dismissButton = { TextButton(onClick = state::cancel) { Text(tr("계속하기", "Stay")) } })
}
