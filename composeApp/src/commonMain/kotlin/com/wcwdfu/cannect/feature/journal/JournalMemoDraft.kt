package com.wcwdfu.cannect.feature.journal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Owns the editor and its server baseline independently of trade-detail refreshes. */
internal class JournalMemoDraft {
    var text by mutableStateOf("")
        private set
    private var savedText by mutableStateOf("")
    var saved by mutableStateOf(false)
        private set
    var savedRevision = 0L
        private set
    val changed: Boolean get() = text != savedText

    fun edit(value: String) {
        text = value
        saved = false
    }

    fun acceptLoaded(value: String, revision: Long) {
        if (revision != savedRevision) return
        if (!changed) text = value
        savedText = value
    }

    fun acceptSaved(submitted: String) {
        savedText = submitted
        savedRevision++
        saved = text == submitted
    }
}
