package com.wcwdfu.cannect.core.ui

import kotlin.test.*

class NavigationGuardTest {
    @Test fun cleanScreenNavigatesImmediately() {
        val guard = NavigationGuardState()
        var destination = "editor"
        guard.navigate { destination = "market" }
        assertEquals("market", destination)
        assertNull(guard.pending)
    }

    @Test fun cancelKeepsDraftAndDoesNotRunDestination() {
        val guard = NavigationGuardState()
        var destination = "editor"
        guard.register(Any(), { true }, { "Draft" }, { "Unsaved" })
        guard.navigate { destination = "market" }
        assertNotNull(guard.pending)
        guard.cancel()
        assertEquals("editor", destination)
        assertNull(guard.pending)
    }

    @Test fun confirmRunsOnlyTheRequestedNavigationOnce() {
        val guard = NavigationGuardState()
        var moves = 0
        guard.register(Any(), { true }, { "Draft" }, { "Unsaved" })
        guard.navigate { moves++ }
        guard.navigate { moves += 10 }
        guard.confirm()
        guard.confirm()
        assertEquals(1, moves)
    }

    @Test fun successfulSaveDisablesConditionBeforeRecomposition() {
        val guard = NavigationGuardState()
        var draft = "changed"
        var saved = "original"
        var moved = false
        guard.register(Any(), { draft != saved }, { "Draft" }, { "Unsaved" })
        saved = draft
        guard.navigate { moved = true }
        assertTrue(moved)
        assertNull(guard.pending)
        draft = "new edit"
        guard.navigate { moved = false }
        assertNotNull(guard.pending)
        assertTrue(moved)
    }

    @Test fun pendingNavigationContinuesWhenSuccessfulSaveRemovesGuard() {
        val guard = NavigationGuardState()
        val editor = Any()
        var moved = false
        guard.register(editor, { true }, { "Draft" }, { "Unsaved" })
        guard.navigate { moved = true }
        guard.unregister(editor)
        guard.completeIfSafe()
        assertTrue(moved)
        assertNull(guard.pending)
    }

    @Test fun pendingNavigationContinuesAfterNotesAreSavedWithoutUnmountingEditor() {
        val guard = NavigationGuardState()
        var dirty = true
        var moved = false
        guard.register(Any(), { dirty }, { "Notes" }, { "Unsaved" })
        guard.navigate { moved = true }
        dirty = false
        guard.completeIfSafe()
        assertTrue(moved)
        assertNull(guard.pending)
    }

    @Test fun nestedDialogWinsAndOtherDraftStillBlocksAfterItCloses() {
        val guard = NavigationGuardState()
        val screen = Any()
        val dialog = Any()
        var moved = false
        guard.register(screen, { true }, { "Screen" }, { "Screen draft" })
        guard.register(dialog, { true }, { "Dialog" }, { "Dialog draft" })
        guard.navigate { moved = true }
        assertEquals("Dialog", guard.pending?.title)
        guard.unregister(dialog)
        guard.completeIfSafe()
        assertFalse(moved)
        guard.confirm()
        assertTrue(moved)
    }
}
