package com.wcwdfu.cannect.core.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MutationStateTest {
    @Test fun consecutiveClicksSendOnlyOneMutationUntilItCompletes() = runTest {
        val state = MutationState()
        val response = CompletableDeferred<Unit>()
        var requests = 0
        repeat(2) {
            state.launch(this) {
                requests++
                response.await()
            }
        }
        assertEquals(1, requests)
        assertTrue(state.running)
        response.complete(Unit)
        yield()
        assertFalse(state.running)
        state.launch(this) { requests++ }
        assertEquals(2, requests)
    }

    @Test fun failureIsRetainedUntilClearedOrAnotherActionStarts() = runTest {
        val state = MutationState()
        val failure = IllegalStateException("Request failed")
        state.launch(this) { throw failure }
        assertSame(failure, state.failure)
        assertFalse(state.running)
        state.clearFailure()
        assertNull(state.failure)
        state.launch(this) { throw failure }
        state.launch(this) { assertNull(state.failure) }
        assertNull(state.failure)
    }

    @Test fun cancellationReleasesMutationWithoutShowingAnError() = runTest {
        val state = MutationState()
        var cleanedUp = false
        state.launch(this) {
            try { awaitCancellation() }
            finally { cleanedUp = true }
        }
        state.cancel()
        yield()
        assertTrue(cleanedUp)
        assertFalse(state.running)
        assertNull(state.failure)
    }

    @Test fun disposedScopeNeverExecutesAnActionOrLeavesItBusy() = runTest {
        val state = MutationState()
        val disposed = Job().apply { cancel() }
        var executed = false
        state.launch(CoroutineScope(coroutineContext + disposed)) { executed = true }
        assertFalse(executed)
        assertFalse(state.running)
        assertNull(state.failure)
    }
}
