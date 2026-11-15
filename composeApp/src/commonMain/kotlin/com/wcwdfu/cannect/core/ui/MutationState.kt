package com.wcwdfu.cannect.core.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Main-thread state owned by one screen or dialog; reserves an action before another click can launch it. */
internal class MutationState {
    var running by mutableStateOf(false)
        private set
    var failure by mutableStateOf<Throwable?>(null)
        private set

    private var job: Job? = null

    fun clearFailure() { failure = null }
    fun cancel() { job?.cancel() }

    fun launch(scope: CoroutineScope, action: suspend () -> Unit) {
        if (running) return
        running = true
        failure = null
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                coroutineContext.ensureActive()
                action()
            }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { failure = error }
            finally { running = false }
        }
    }
}
