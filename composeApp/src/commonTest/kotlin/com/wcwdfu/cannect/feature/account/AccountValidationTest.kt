package com.wcwdfu.cannect.feature.account

import kotlin.test.*

class AccountValidationTest {
    @Test
    fun nicknameLimitCountsUnicodeCharactersInsteadOfUtf16Units() {
        assertEquals(3, unicodeLength("가😀A"))
        assertEquals(15, unicodeLength("😀".repeat(15)))
    }

    @Test
    fun emailPreviewDoesNotExposeTheFullLocalPart() {
        assertEquals("a•••@example.com", maskedEmail("alice.private@example.com"))
        assertEquals("••••", maskedEmail("invalid"))
    }
}
