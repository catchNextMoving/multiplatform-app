package com.wcwdfu.cannect.feature.community

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ui.AppBackHandler
import com.wcwdfu.cannect.core.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CommunityBlocks(repository: CommunityRepository, onBack: () -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(1) }
    var attempt by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<CommunityBlockPage?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var mutationFailure by remember { mutableStateOf<Throwable?>(null) }
    val scope = rememberCoroutineScope()
    AppBackHandler { if (!busy) onBack() }
    LaunchedEffect(page, attempt) {
        loading = true
        failure = null
        try { data = repository.blocks(page) }
        catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { failure = error }
        finally { loading = false }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { TextButton(onClick = onBack, enabled = !busy) { Text(tr("목록으로", "Back to posts")) } }
        item {
            Text(tr("차단한 사용자", "Blocked users"), style = MaterialTheme.typography.headlineSmall)
            Text(tr("차단을 해제하면 사용자의 글과 댓글을 다시 볼 수 있습니다.", "Unblock a user to see their posts and comments again."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        failure?.let { error -> item { CommunityErrorPanel(error) { attempt++ } } }
        mutationFailure?.let { error -> item { CommunityErrorPanel(error) } }
        if (!loading && failure == null && data?.users.isNullOrEmpty()) item {
            Text(tr("차단한 사용자가 없습니다.", "You have not blocked anyone."), Modifier.padding(vertical = 20.dp))
        }
        items(data?.users.orEmpty(), key = { it.id }) { user ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(user.name.ifBlank { tr("사용자", "User") }, style = MaterialTheme.typography.titleMedium)
                        Text(communityDate(user.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = {
                        if (!busy && !loading) scope.launch {
                            busy = true
                            mutationFailure = null
                            try {
                                repository.unblock(user.id)
                                loading = true
                                if (page > 1 && data?.users?.size == 1) page-- else attempt++
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (error: Exception) { mutationFailure = error }
                            finally { busy = false }
                        }
                    }, enabled = !busy && !loading) { Text(tr("차단 해제", "Unblock")) }
                }
            }
        }
        data?.let { current ->
            if (current.totalPages > 1) item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    OutlinedButton(onClick = { page-- }, enabled = page > 1 && !busy && !loading) { Text(tr("이전", "Previous")) }
                    Text("$page / ${current.totalPages}", Modifier.padding(top = 14.dp))
                    OutlinedButton(onClick = { page++ }, enabled = page < current.totalPages && !busy && !loading) { Text(tr("다음", "Next")) }
                }
            }
        }
    }
}
