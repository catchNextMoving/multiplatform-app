package com.wcwdfu.cannect.feature.journal

import kotlin.test.*

class JournalMemoDraftTest {
    @Test fun refreshPreservesUnsavedNotesAndUpdatesTheirBaseline() {
        val draft = JournalMemoDraft()
        draft.acceptLoaded("original", draft.savedRevision)
        draft.edit("local edit")
        draft.acceptLoaded("server edit", draft.savedRevision)
        assertEquals("local edit", draft.text)
        assertTrue(draft.changed)
        draft.edit("server edit")
        assertFalse(draft.changed)
    }

    @Test fun refreshStartedBeforeSaveCannotRestoreTheOldMemo() {
        val draft = JournalMemoDraft()
        draft.acceptLoaded("original", draft.savedRevision)
        val revisionBeforeSave = draft.savedRevision
        draft.edit("saved edit")
        draft.acceptSaved("saved edit")
        draft.acceptLoaded("original", revisionBeforeSave)
        assertEquals("saved edit", draft.text)
        assertFalse(draft.changed)
        assertTrue(draft.saved)
    }

    @Test fun saveAcknowledgementDoesNotMarkNewerEditsAsSaved() {
        val draft = JournalMemoDraft()
        draft.edit("submitted")
        draft.edit("newer edit")
        draft.acceptSaved("submitted")
        assertEquals("newer edit", draft.text)
        assertTrue(draft.changed)
        assertFalse(draft.saved)
    }

    @Test fun cleanDraftFollowsServerRefresh() {
        val draft = JournalMemoDraft()
        draft.acceptLoaded("original", draft.savedRevision)
        draft.acceptLoaded("updated", draft.savedRevision)
        assertEquals("updated", draft.text)
        assertFalse(draft.changed)
    }
}
