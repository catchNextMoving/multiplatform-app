package com.wcwdfu.cannect.core

import io.ktor.http.Cookie
import io.ktor.http.Url
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class StoredCookiesTest {
    private val origin = Url("https://api.cannect.test")

    @Test
    fun cookiesAreBoundToExactOriginIncludingSchemeAndPort() = runTest {
        val cookies = StoredCookies(MemoryStore(), origin)
        cookies.addCookie(origin, Cookie("WEASEL_SESSION", "private", path = "/"))
        assertEquals(1, cookies.get(origin).size)
        assertTrue(cookies.get(Url("https://attacker.test")).isEmpty())
        assertTrue(cookies.get(Url("https://sub.api.cannect.test")).isEmpty())
        assertTrue(cookies.get(Url("https://api.cannect.test:444")).isEmpty())
        assertTrue(cookies.get(Url("http://api.cannect.test:443")).isEmpty())
    }

    @Test
    fun foreignResponsesAndCookieDomainsCannotInjectCookies() = runTest {
        val cookies = StoredCookies(MemoryStore(), origin)
        cookies.addCookie(Url("https://attacker.test"), Cookie("WEASEL_SESSION", "foreign", path = "/"))
        cookies.addCookie(origin, Cookie("WEASEL_SESSION", "wrong-domain", domain = "attacker.test", path = "/"))
        cookies.addCookie(Url("http://api.cannect.test:443"), Cookie("WEASEL_SESSION", "downgrade", path = "/"))
        assertTrue(cookies.get(origin).isEmpty())
        cookies.addCookie(origin, Cookie("WEASEL_SESSION", "allowed-parent", domain = ".cannect.test", path = "/"))
        assertEquals("allowed-parent", cookies.get(origin).single().value)
        assertTrue(cookies.get(Url("https://other.cannect.test")).isEmpty())
    }

    @Test
    fun pathMatchingUsesDirectoryBoundaries() = runTest {
        val cookies = StoredCookies(MemoryStore(), origin)
        cookies.addCookie(origin, Cookie("restricted", "value", path = "/api/private"))
        assertEquals(1, cookies.get(Url("https://api.cannect.test/api/private")).size)
        assertEquals(1, cookies.get(Url("https://api.cannect.test/api/private/posts")).size)
        assertTrue(cookies.get(Url("https://api.cannect.test/api/private-other")).isEmpty())
        assertTrue(cookies.get(origin).isEmpty())
    }

    @Test
    fun expiredAndMaxAgeZeroCookiesAreNotReturnedAfterRestart() = runTest {
        val store = MemoryStore()
        val cookies = StoredCookies(store, origin)
        cookies.addCookie(origin, Cookie("expired", "secret", path = "/", expires = GMTDate(nowMillis() - 1000)))
        cookies.addCookie(origin, Cookie("session", "live", path = "/", maxAge = 60))
        cookies.addCookie(origin, Cookie("session", "", path = "/", maxAge = 0))
        cookies.addCookie(origin, Cookie("fresh", "ok", path = "/", maxAge = 60))
        val restored = StoredCookies(store, origin).get(origin)
        assertEquals(listOf("fresh"), restored.map { it.name })
        assertNotNull(restored.single().expires)
    }

    @Test
    fun maxAgeTakesPrecedenceOverExpires() = runTest {
        val cookies = StoredCookies(MemoryStore(), origin)
        cookies.addCookie(origin, Cookie("keep", "value", path = "/", maxAge = 60, expires = GMTDate(nowMillis() - 1000)))
        cookies.addCookie(origin, Cookie("discard", "value", path = "/", maxAge = 0, expires = GMTDate(nowMillis() + 60_000)))
        assertEquals(listOf("keep"), cookies.get(origin).map { it.name })
    }

    @Test
    fun secureCookieIsNeverReturnedOverHttp() = runTest {
        val local = Url("http://10.0.2.2:8080")
        val cookies = StoredCookies(MemoryStore(), local)
        cookies.addCookie(local, Cookie("WEASEL_SESSION", "private", path = "/", secure = true))
        assertTrue(cookies.get(local).isEmpty())
    }

    @Test
    fun logoutRemovesAllSessionPathsButPreservesGuestIdentity() = runTest {
        val store = MemoryStore()
        val cookies = StoredCookies(store, origin)
        listOf("WEASEL_SESSION", "JSESSIONID", "XSRF-TOKEN").forEach { name ->
            cookies.addCookie(origin, Cookie(name, "private-$name", path = "/"))
            cookies.addCookie(origin, Cookie(name, "private-nested-$name", path = "/api"))
        }
        cookies.addCookie(origin, Cookie("guest-chart-search", "guest-identity", path = "/"))
        cookies.clearSession()
        val restored = StoredCookies(store, origin).get(Url("https://api.cannect.test/api/v1/public/ping"))
        assertEquals(listOf("guest-chart-search"), restored.map { it.name })
        assertEquals("guest-identity", restored.single().value)
        assertFalse(store.getString("httpCookies:https://api.cannect.test:443").orEmpty().contains("private-"))
    }

    @Test
    fun corruptPersistedStateDoesNotCrashNetworkInitialization() = runTest {
        val store = MemoryStore()
        store.putString("httpCookies:https://api.cannect.test:443", "not-json")
        assertTrue(StoredCookies(store, origin).get(origin).isEmpty())
    }
}
