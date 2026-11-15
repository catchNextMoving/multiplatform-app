package com.wcwdfu.cannect.core

import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.http.Cookie
import io.ktor.http.Url
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal class StoredCookies(private val store: KeyValueStore, private val origin: Url) : CookiesStorage {
    private val mutex = Mutex()
    private val key = "httpCookies:${origin.protocol.name}://${origin.host}:${origin.port}"
    private val cookies = mutableListOf<Cookie>()

    init {
        val saved = runCatching { AppJson.parseToJsonElement(store.getString(key) ?: "[]") as JsonArray }.getOrNull()
        saved?.forEach { entry ->
            val value = entry.objectOrEmpty()
            if (value.text("name").isNotBlank()) cookies += Cookie(
                name = value.text("name"), value = value.text("value"), domain = origin.host,
                path = value.text("path", "/"), secure = value.flag("secure"), httpOnly = value.flag("httpOnly"),
                expires = value.long("expires").takeIf { it > 0 }?.let { GMTDate(it) },
            )
        }
    }

    override suspend fun get(requestUrl: Url): List<Cookie> = mutex.withLock {
        if (requestUrl.protocol != origin.protocol || requestUrl.host != origin.host || requestUrl.port != origin.port) return@withLock emptyList()
        if (cookies.removeAll { it.expires?.timestamp?.let { time -> time <= nowMillis() } == true }) persist()
        val requestPath = requestUrl.encodedPath.ifEmpty { "/" }
        cookies.filter {
            val path = it.path ?: "/"
            (!it.secure || requestUrl.protocol.name == "https") &&
                (requestPath == path || requestPath.startsWith(if (path.endsWith('/')) path else "$path/"))
        }
    }

    override suspend fun addCookie(requestUrl: Url, cookie: Cookie) = mutex.withLock {
        if (requestUrl.protocol != origin.protocol || requestUrl.host != origin.host || requestUrl.port != origin.port) return@withLock
        val domain = cookie.domain?.trimStart('.')
        if (domain != null && origin.host != domain && !origin.host.endsWith(".$domain")) return@withLock
        val path = cookie.path ?: "/"
        cookies.removeAll { it.name == cookie.name && it.path == path }
        val expiration = cookie.maxAge?.let { nowMillis() + it.toLong() * 1000 } ?: cookie.expires?.timestamp
        if (expiration == null || expiration > nowMillis()) cookies += cookie.copy(
            domain = origin.host, path = path, maxAge = null, expires = expiration?.let { GMTDate(it) },
        )
        persist()
    }

    suspend fun clearSession() = mutex.withLock {
        cookies.removeAll { it.name in setOf("WEASEL_SESSION", "JSESSIONID", "XSRF-TOKEN") }
        persist()
    }

    private fun persist() {
        store.putString(key, buildJsonArray {
            cookies.forEach { cookie -> add(buildJsonObject {
                put("name", cookie.name)
                put("value", cookie.value)
                put("path", cookie.path ?: "/")
                put("secure", cookie.secure)
                put("httpOnly", cookie.httpOnly)
                put("expires", cookie.expires?.timestamp ?: 0)
            }) }
        }.toString())
    }

    override fun close() {}
}
