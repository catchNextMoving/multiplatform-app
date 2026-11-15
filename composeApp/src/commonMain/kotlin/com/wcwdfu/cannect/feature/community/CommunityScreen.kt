package com.wcwdfu.cannect.feature.community

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.ui.tr
import com.wcwdfu.cannect.core.ui.LocalLanguage
import kotlinx.coroutines.CancellationException

@Composable
fun CommunityScreen(services: AppServices, onLogin: () -> Unit) {
    val user by services.session.user.collectAsState()
    val repository = remember(services.api) { CommunityRepository(services.api) }
    var selectedId by rememberSaveable(user?.accountId) { mutableStateOf<String?>(null) }
    var creating by rememberSaveable(user?.accountId) { mutableStateOf(false) }
    var showingBlocks by rememberSaveable(user?.accountId) { mutableStateOf(false) }
    var feedName by rememberSaveable(user?.accountId) { mutableStateOf(CommunityFeed.FREE.name) }
    var refresh by remember { mutableIntStateOf(0) }
    val feed = CommunityFeed.valueOf(feedName)
    when {
        showingBlocks -> CommunityBlocks(repository, onBack = {
            showingBlocks = false
            refresh++
        })
        creating -> CommunityEditor(repository, services, feed.category ?: "free", null, onBack = { creating = false }) { post ->
            creating = false
            selectedId = post.id
            refresh++
        }
        selectedId != null -> key(selectedId) {
            CommunityDetail(repository, services, selectedId!!, onLogin, onBack = {
                selectedId = null
                refresh++
            })
        }
        else -> CommunityFeedView(repository, feed, user != null, refresh, onLogin,
            onFeed = { feedName = it.name }, onPost = { selectedId = it },
            onBlocks = { if (user == null) onLogin() else showingBlocks = true },
            onWrite = { if (user == null) onLogin() else creating = true })
    }
}

@Composable
private fun CommunityFeedView(
    repository: CommunityRepository, feed: CommunityFeed, signedIn: Boolean, refresh: Int,
    onLogin: () -> Unit, onFeed: (CommunityFeed) -> Unit, onPost: (String) -> Unit, onBlocks: () -> Unit, onWrite: () -> Unit,
) {
    var page by rememberSaveable(feed) { mutableIntStateOf(1) }
    var attempt by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<CommunityPage?>(null) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var loading by remember { mutableStateOf(true) }
    val english = LocalLanguage.current == "en"
    LaunchedEffect(feed, page, refresh, attempt) {
        loading = true
        data = null
        failure = null
        try { data = repository.posts(feed, page) }
        catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { failure = error }
        finally { loading = false }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text("COMMUNITY", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelLarge)
            Text(tr("함께 읽는 시장", "Read the market together"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(tr("발견한 흐름과 생각을 나누세요.", "Share the patterns and ideas you discover."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CommunityFeed.entries.filter { it.category != null }.forEach { item ->
                    FilterChip(selected = feed == item, onClick = { onFeed(item) }, label = { Text(tr(item.korean, item.english)) })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CommunityFeed.entries.filter { it.category == null }.forEach { item ->
                    FilterChip(selected = feed == item, onClick = { if (signedIn) onFeed(item) else onLogin() }, label = { Text(tr(item.korean, item.english)) })
                }
                AssistChip(onClick = onBlocks, label = { Text(tr("차단 관리", "Blocked users")) })
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { attempt++ }) { Text(tr("새로고침", "Refresh")) }
                if (feed.category != "notices") Button(onClick = onWrite) { Text(tr("글쓰기", "Write a post")) }
            }
        }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        failure?.let { error -> item { CommunityErrorPanel(error) { attempt++ } } }
        if (!loading && failure == null && data?.posts.isNullOrEmpty() && data?.comments.isNullOrEmpty()) item {
            Text(tr("아직 표시할 활동이 없습니다.", "There is no activity here yet."), Modifier.padding(vertical = 30.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(data?.posts.orEmpty(), key = { it.id }) { post ->
            ElevatedCard(onClick = { onPost(post.id) }, enabled = !post.deleted, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (post.pinned) Text(tr("고정된 글", "Pinned"), color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelMedium)
                    Text(if (post.deleted) tr("삭제된 게시글입니다.", "This post was deleted.") else post.localizedTitle(english), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (post.localizedText(english).isNotBlank()) Text(post.localizedText(english), maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${post.authorName} · ${communityDate(post.createdAt)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(tr("좋아요 ${post.likes} · 댓글 ${post.commentCount} · 조회 ${post.views}", "${post.likes} likes · ${post.commentCount} comments · ${post.views} views"), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        items(data?.comments.orEmpty(), key = { "comment-${it.id}" }) { comment ->
            ElevatedCard(onClick = { onPost(comment.postId) }, enabled = !comment.postDeleted, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text(if (comment.deleted) tr("삭제된 댓글입니다.", "This comment was deleted.") else comment.content,
                        style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Text("${comment.authorName} · ${communityDate(comment.createdAt)}", style = MaterialTheme.typography.labelMedium)
                    Text(if (comment.postDeleted) tr("원본 게시글이 삭제되었습니다.", "The original post was deleted.") else tr("게시글에서 보기", "View in post"),
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        data?.let { current ->
            if (current.totalPages > 1) item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    OutlinedButton(onClick = { page-- }, enabled = page > 1 && !loading) { Text(tr("이전", "Previous")) }
                    Text("$page / ${current.totalPages}", Modifier.padding(top = 14.dp))
                    OutlinedButton(onClick = { page++ }, enabled = page < current.totalPages && !loading) { Text(tr("다음", "Next")) }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

internal fun communityDate(value: String): String = value.take(16).replace('T', ' ')
