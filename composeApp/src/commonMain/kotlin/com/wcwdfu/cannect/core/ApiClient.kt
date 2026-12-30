package com.wcwdfu.cannect.core

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

class ApiException(val status: Int, val code: String?, override val message: String, val details: JsonElement? = null) : Exception(message)

class ApiClient(private val config: ApiConfig, store: KeyValueStore, client: HttpClient? = null) {
    private val origin = Url(config.baseUrl)
    private val cookieStore = StoredCookies(store, origin)
    private val csrfMutex = Mutex()
    private val sessionMutex = Mutex()
    private val generation = MutableStateFlow(0L)
    private val closed = MutableStateFlow(false)
    internal val sessionGeneration: Long get() = generation.value
    private val mutableSessionExpired = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val sessionExpired = mutableSessionExpired.asSharedFlow()
    private val baseHttp = client ?: platformHttpClient()
    private val ownsBaseHttp = client == null
    private val http = baseHttp.config {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            requestTimeoutMillis = 320_000
            socketTimeoutMillis = 320_000
        }
    }

    suspend fun get(path: String, query: Map<String, String> = emptyMap()): JsonElement = request(HttpMethod.Get, path, query)
    suspend fun post(path: String, body: JsonElement? = null): JsonElement = request(HttpMethod.Post, path, body = body)
    suspend fun put(path: String, body: JsonElement? = null): JsonElement = request(HttpMethod.Put, path, body = body)
    suspend fun patch(path: String, body: JsonElement? = null): JsonElement = request(HttpMethod.Patch, path, body = body)
    suspend fun delete(path: String, body: JsonElement? = null): JsonElement = request(HttpMethod.Delete, path, body = body)

    /** The receipt is a bearer credential: keep it out of URLs and permit only its owning endpoint. */
    suspend fun accountDeletionStatus(receipt: String): JsonElement {
        require(Regex("[A-Za-z0-9_-]{43}").matches(receipt))
        return safeRequest { execute(HttpMethod.Get, "/api/v1/auth/account-deletion/status", receipt = receipt) }
    }

    suspend fun refreshCsrf() = csrfMutex.withLock { safeRequest { execute(HttpMethod.Get, "/api/v1/public/ping") } }
    suspend fun clearSession() = sessionMutex.withLock {
        generation.value++
        cookieStore.clearSession()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        http.close()
        if (ownsBaseHttp) baseHttp.close()
    }

    suspend fun multipart(
        path: String,
        fields: Map<String, String> = emptyMap(),
        files: List<UploadPart>,
        jsonFields: Set<String> = emptySet(),
    ): JsonElement {
        val requestGeneration = generation.value
        val csrf = csrfToken(requestGeneration)
        return safeRequest {
            val cookies = requestCookies(path, requestGeneration)
            decode(http.post(endpoint(path)) {
                if (cookies.isNotBlank()) header(HttpHeaders.Cookie, cookies)
                header("X-Cannect-Client", "mobile")
                header("X-XSRF-TOKEN", csrf)
                accept(ContentType.Application.Json)
                setBody(MultiPartFormDataContent(formData {
                    fields.forEach { (key, value) ->
                        append(key, value, Headers.build {
                            if (key in jsonFields) append(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                        })
                    }
                    files.forEach { file ->
                        val safeName = file.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "chart.png" }
                        append(file.fieldName, file.bytes, Headers.build {
                            append(HttpHeaders.ContentType, file.mimeType)
                            append(HttpHeaders.ContentDisposition, "filename=\"$safeName\"")
                        })
                    }
                }))
            }, requestGeneration)
        }
    }

    private suspend fun request(method: HttpMethod, path: String, query: Map<String, String> = emptyMap(), body: JsonElement? = null): JsonElement {
        val requestGeneration = generation.value
        val csrf = if (method != HttpMethod.Get) csrfToken(requestGeneration) else null
        return try { safeRequest { execute(method, path, query, body, csrf, requestGeneration) } } catch (error: ApiException) {
            // Startup's anonymous 401 can invalidate a simultaneous public market read.
            // Discard that response (including cookies), then retry this public read once.
            val publicMarketRead = method == HttpMethod.Get && path in PUBLIC_MARKET_PATHS
            if (error.code != "SESSION_CHANGED" || !publicMarketRead) throw error
            safeRequest { execute(method, path, query, requestGeneration = generation.value) }
        }
    }

    private suspend fun execute(method: HttpMethod, path: String, query: Map<String, String> = emptyMap(), body: JsonElement? = null, csrf: String? = null, requestGeneration: Long = generation.value, receipt: String? = null): JsonElement {
        val cookies = requestCookies(path, requestGeneration)
        return decode(http.request(endpoint(path)) {
            this.method = method
            applyAuthTimeout(path, method)
            url { query.forEach { (name, value) -> parameters.append(name, value) } }
            accept(ContentType.Application.Json)
            header("X-Cannect-Client", "mobile")
            if (receipt != null) header("X-Account-Deletion-Receipt", receipt)
            if (cookies.isNotBlank()) header(HttpHeaders.Cookie, cookies)
            if (csrf != null) header("X-XSRF-TOKEN", csrf)
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }, requestGeneration)
    }

    private fun HttpRequestBuilder.applyAuthTimeout(path: String, method: HttpMethod) {
        val millis = when {
            path == "/api/v1/public/ping" || (path == "/api/v1/auth/me" && method == HttpMethod.Get) -> 10_000L
            path == "/api/v1/auth/me" && method == HttpMethod.Delete -> 30_000L
            path.startsWith("/api/v1/auth/") -> 20_000L
            else -> return
        }
        timeout {
            requestTimeoutMillis = millis
            socketTimeoutMillis = millis
        }
    }

    private suspend fun csrfToken(requestGeneration: Long): String = csrfMutex.withLock {
        requireCurrentSession(requestGeneration)
        var token = cookieStore.get(Url(endpoint("/api/v1/public/ping"))).find { it.name == "XSRF-TOKEN" }?.value
        if (token.isNullOrBlank()) {
            safeRequest { execute(HttpMethod.Get, "/api/v1/public/ping", requestGeneration = requestGeneration) }
            token = cookieStore.get(Url(endpoint("/api/v1/public/ping"))).find { it.name == "XSRF-TOKEN" }?.value
        }
        token?.decodeURLPart() ?: throw ApiException(0, "CSRF_UNAVAILABLE", "보안 세션을 준비하지 못했습니다. 다시 시도해 주세요.")
    }

    private suspend fun requestCookies(path: String, requestGeneration: Long): String = sessionMutex.withLock {
        requireCurrentSession(requestGeneration)
        cookieStore.get(Url(endpoint(path))).joinToString("; ") { renderCookieHeader(it) }
    }

    private fun requireCurrentSession(requestGeneration: Long) {
        if (closed.value) throw ApiException(0, "CLIENT_CLOSED", "이 화면의 연결이 종료되었습니다.")
        if (requestGeneration != generation.value) throw ApiException(0, "SESSION_CHANGED", "로그인 상태가 변경되었습니다. 다시 시도해 주세요.")
    }

    private fun endpoint(path: String): String {
        require(path.startsWith("/api/") && !path.contains("..") && !path.contains('#'))
        return config.baseUrl.trimEnd('/') + path
    }

    private suspend fun decode(response: HttpResponse, requestGeneration: Long): JsonElement {
        val text = response.bodyAsText()
        sessionMutex.withLock {
            requireCurrentSession(requestGeneration)
            response.setCookie().forEach { cookieStore.addCookie(response.request.url, it) }
        }
        val value = if (text.isBlank()) JsonNull else runCatching { AppJson.parseToJsonElement(text) }.getOrNull()
        if (response.status.value !in 200..299) {
            if (response.status.value == 401) mutableSessionExpired.tryEmit(requestGeneration)
            val error = value?.objectOrEmpty()
            val retryAfter = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull()?.coerceIn(0, 86_400)
            val details = if (retryAfter != null) buildJsonObject {
                (error?.get("details") as? JsonObject)?.forEach { (key, value) -> put(key, value) }
                put("retryAfterSeconds", retryAfter)
            } else error?.get("details") ?: error?.get("fieldErrors")
            throw ApiException(response.status.value, error?.optionalText("code"), error?.text("message")?.takeIf { it.isNotBlank() }
                ?: "요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.", details)
        }
        return value ?: throw ApiException(0, "INVALID_RESPONSE", "서버 응답을 읽지 못했습니다. 잠시 후 다시 시도해 주세요.")
    }

    private suspend fun <T> safeRequest(block: suspend () -> T): T = try { block() } catch (error: CancellationException) {
        throw error
    } catch (error: ApiException) {
        throw error
    } catch (error: Exception) {
        if (config.isDebug) {
            val frame = error.stackTraceToString().lineSequence().firstOrNull { it.trim().startsWith("at com.wcwdfu.cannect.") }?.trim()
            println("Cannect network failure: ${error::class.simpleName}; ${frame ?: "no app frame"}")
        }
        throw ApiException(0, "NETWORK_ERROR", "서버에 연결하지 못했습니다. 인터넷 연결을 확인하고 다시 시도해 주세요.")
    }

    private companion object {
        val PUBLIC_MARKET_PATHS = setOf("/api/v1/market/catalog", "/api/v1/market/candles", "/api/v1/market/candles/latest")
    }
}
