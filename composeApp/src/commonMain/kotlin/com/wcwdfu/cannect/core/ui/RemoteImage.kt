package com.wcwdfu.cannect.core.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.ktor.http.URLProtocol
import io.ktor.http.Url

/** Remote content may only load from explicitly trusted application origins. */
@Composable
fun RemoteImage(url: String, contentDescription: String, permittedOrigins: Set<String>, modifier: Modifier = Modifier) {
    val allowed = remember(url, permittedOrigins) { isAllowedRemoteImageUrl(url, permittedOrigins) }
    var retry by remember(url) { mutableIntStateOf(0) }
    var loading by remember(url, retry) { mutableStateOf(true) }
    var failed by remember(url, retry) { mutableStateOf(false) }
    val context = LocalPlatformContext.current
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f), contentAlignment = Alignment.Center) {
            if (!allowed) Text(tr("이 이미지 주소는 앱에서 열 수 없습니다.", "This image address cannot be loaded in the app."), Modifier.padding(20.dp))
            else {
                key(url, retry) {
                    val request = remember(url, retry, context) {
                        ImageRequest.Builder(context).data(url).size(1200, 1200).crossfade(true)
                            .diskCachePolicy(CachePolicy.DISABLED).build()
                    }
                    AsyncImage(model = request, contentDescription = contentDescription, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                        onLoading = { loading = true },
                        onSuccess = {
                            loading = false
                            failed = false
                        },
                        onError = {
                            loading = false
                            failed = true
                        })
                }
                if (loading) CircularProgressIndicator(Modifier.size(28.dp))
                if (failed) Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("이미지를 불러오지 못했습니다.", "Could not load this image."))
                    TextButton(onClick = { retry++ }) { Text(tr("다시 시도", "Try again")) }
                }
            }
        }
    }
}

internal fun isAllowedRemoteImageUrl(value: String, permittedOrigins: Set<String>): Boolean {
    if (value.length > 4096 || value.any { it.isWhitespace() || it == '\\' }) return false
    val url = runCatching { Url(value) }.getOrNull() ?: return false
    if (url.user != null || url.password != null || url.host.isBlank()) return false
    if (url.protocol != URLProtocol.HTTPS && !(url.protocol == URLProtocol.HTTP && url.host == "10.0.2.2")) return false
    return permittedOrigins.any { origin ->
        val allowed = runCatching { Url(origin) }.getOrNull()
        allowed != null && url.protocol == allowed.protocol && url.host.equals(allowed.host, ignoreCase = true) && url.port == allowed.port
    }
}
