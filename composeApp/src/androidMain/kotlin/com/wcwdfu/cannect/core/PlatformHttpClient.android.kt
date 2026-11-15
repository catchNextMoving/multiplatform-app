package com.wcwdfu.cannect.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.RequestBody
import okio.BufferedSink

internal actual fun platformHttpClient(): HttpClient = HttpClient(OkHttp) {
    engine {
        // A lost response must not silently repeat a search charge, post, or deletion request.
        config {
            // Reads may recover stale sockets; one-shot mutation bodies prevent replay after sending.
            retryOnConnectionFailure(true)
            addInterceptor { chain ->
                val request = chain.request()
                val body = request.body
                if (request.method in setOf("POST", "PUT", "PATCH", "DELETE") && body != null) {
                    // OkHttp's 503/421 follow-ups are separate from connection-failure retries.
                    val oneShot = object : RequestBody() {
                        override fun contentType() = body.contentType()
                        override fun contentLength(): Long = body.contentLength()
                        override fun isDuplex(): Boolean = body.isDuplex()
                        override fun isOneShot(): Boolean = true
                        override fun writeTo(sink: BufferedSink) { body.writeTo(sink) }
                    }
                    chain.proceed(request.newBuilder().method(request.method, oneShot).build())
                } else chain.proceed(request)
            }
        }
    }
}
