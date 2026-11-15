package com.wcwdfu.cannect

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.ui.AppBackHandler
import com.wcwdfu.cannect.core.ui.LocalLanguage
import com.wcwdfu.cannect.core.ui.LocalNavigationGuard
import com.wcwdfu.cannect.core.ui.NavigationGuardDialog
import com.wcwdfu.cannect.core.ui.NavigationGuardState
import com.wcwdfu.cannect.core.ui.tr
import com.wcwdfu.cannect.feature.account.AccountScreen
import com.wcwdfu.cannect.feature.community.CommunityScreen
import com.wcwdfu.cannect.feature.home.HomeScreen
import com.wcwdfu.cannect.feature.journal.JournalScreen
import com.wcwdfu.cannect.feature.market.MarketScreen
import com.wcwdfu.cannect.feature.market.MarketTarget
import com.wcwdfu.cannect.feature.search.SearchScreen
import kotlinx.coroutines.CancellationException

private val DarkColors = darkColorScheme(
    primary = Color(0xFF72ABFF), onPrimary = Color(0xFF002F67), primaryContainer = Color(0xFF12447E),
    secondary = Color(0xFF35D2FF), secondaryContainer = Color(0xFF173963), onSecondaryContainer = Color(0xFFC1DDFF),
    tertiary = Color(0xFF2AD4A8), background = Color(0xFF0B1220),
    surface = Color(0xFF0B1220), surfaceContainer = Color(0xFF121D2B), surfaceContainerHigh = Color(0xFF1B293B),
    surfaceVariant = Color(0xFF1D2A3D), onSurface = Color(0xFFEAF0FA), onSurfaceVariant = Color(0xFF9BAEC8),
    outline = Color(0xFF43536B), outlineVariant = Color(0xFF243349),
)
private val LightColors = lightColorScheme(
    primary = Color(0xFF1263CE), secondary = Color(0xFF006B8A), tertiary = Color(0xFF007A60),
    background = Color(0xFFF5F7FC), surface = Color(0xFFF5F7FC), surfaceContainer = Color.White,
    onSurface = Color(0xFF10213B), onSurfaceVariant = Color(0xFF50617A),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(services: AppServices) {
    val language by services.language.collectAsState()
    val dark by services.darkTheme.collectAsState()
    val user by services.session.user.collectAsState()
    val sessionIdentity = user?.let { "account:${it.accountId ?: it.email}" } ?: "guest"
    // Replacing the holder on account changes discards the previous owner's saved tab data.
    val tabStates = key(sessionIdentity) { rememberSaveableStateHolder() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var account by rememberSaveable { mutableStateOf(false) }
    var marketTarget by remember { mutableStateOf<MarketTarget?>(null) }
    LaunchedEffect(sessionIdentity) { marketTarget = null }
    val sessionMessage by services.session.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val navigation = remember(sessionIdentity) { NavigationGuardState() }
    LaunchedEffect(services) {
        try { services.session.refresh() } catch (error: CancellationException) { throw error } catch (_: Exception) { /* Screens provide explicit retry. */ }
    }
    CompositionLocalProvider(LocalLanguage provides language, LocalNavigationGuard provides navigation) {
        MaterialTheme(colorScheme = if (dark) DarkColors else LightColors) {
            LaunchedEffect(sessionMessage) {
                sessionMessage?.let {
                    snackbar.showSnackbar(it)
                    services.session.message.value = null
                }
            }
            AppBackHandler(!account && tab != 0) { navigation.navigate { tab = 0 } }
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbar) },
                topBar = {
                    if (!account) CenterAlignedTopAppBar(
                        title = { Text("cannect", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black) },
                        navigationIcon = { Text("  C /", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black) },
                        actions = {
                            TextButton(onClick = { navigation.navigate { account = true } }) {
                                Text(if (user == null) tr("로그인", "Sign in") else (user?.nickname ?: user?.name ?: "").take(8))
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    )
                },
                bottomBar = {
                    if (!account) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        val labels = listOf(tr("홈", "Home"), tr("차트 검색", "Search"), tr("시장", "Markets"), tr("커뮤니티", "Community"), tr("매매일지", "Journal"))
                        labels.forEachIndexed { index, label ->
                            NavigationBarItem(selected = tab == index, onClick = { if (tab != index) navigation.navigate { tab = index } },
                                icon = { TabIcon(index) }, label = { Text(label, maxLines = 1) })
                        }
                    }
                },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    key(sessionIdentity) { tabStates.SaveableStateProvider(if (account) "account" else "tab-$tab") {
                        if (account) AccountScreen(services) { navigation.navigate { account = false } } else when (tab) {
                            0 -> HomeScreen(services,
                                onSearch = { navigation.navigate { tab = 1 } },
                                onMarket = { navigation.navigate {
                                    marketTarget = null
                                    tab = 2
                                } },
                                onCommunity = { navigation.navigate { tab = 3 } },
                                onJournal = { navigation.navigate { tab = 4 } })
                            1 -> SearchScreen(services, onLogin = { navigation.navigate { account = true } }, onOpenMarket = { listing, timeframe, start, end ->
                                navigation.navigate {
                                    marketTarget = MarketTarget(listing, timeframe, start, end)
                                    tab = 2
                                }
                            })
                            2 -> MarketScreen(services, marketTarget)
                            3 -> CommunityScreen(services, onLogin = { navigation.navigate { account = true } })
                            4 -> JournalScreen(services, onLogin = { navigation.navigate { account = true } })
                        }
                    } }
                }
            }
            NavigationGuardDialog(navigation)
        }
    }
}

@Composable
private fun TabIcon(index: Int) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(23.dp)) {
        val w = size.width
        val stroke = Stroke(1.8.dp.toPx())
        fun point(x: Float, y: Float) = Offset(w * x, w * y)
        when (index) {
            0 -> drawPath(Path().apply {
                moveTo(w * .12f, w * .43f); lineTo(w * .5f, w * .12f); lineTo(w * .88f, w * .43f)
                lineTo(w * .88f, w * .88f); lineTo(w * .6f, w * .88f); lineTo(w * .6f, w * .6f)
                lineTo(w * .4f, w * .6f); lineTo(w * .4f, w * .88f); lineTo(w * .12f, w * .88f); close()
            }, color, style = stroke)
            1 -> {
                drawCircle(color, w * .29f, point(.42f, .42f), style = stroke)
                drawLine(color, point(.65f, .65f), point(.9f, .9f), 1.8.dp.toPx())
            }
            2 -> listOf(.28f to .5f, .5f to .3f, .73f to .45f).forEach { (x, y) ->
                drawLine(color, point(x, y - .2f), point(x, y + .4f), 1.5.dp.toPx())
                drawRect(color, point(x - .065f, y), Size(w * .13f, w * .22f))
            }
            3 -> {
                drawRoundRect(color, point(.1f, .15f), Size(w * .8f, w * .6f), style = stroke)
                drawLine(color, point(.25f, .75f), point(.25f, .94f), 1.8.dp.toPx())
                drawLine(color, point(.25f, .94f), point(.45f, .75f), 1.8.dp.toPx())
            }
            else -> {
                drawRoundRect(color, point(.17f, .1f), Size(w * .68f, w * .8f), style = stroke)
                for (y in listOf(.34f, .52f, .7f)) drawLine(color, point(.33f, y), point(.69f, y), 1.8.dp.toPx())
            }
        }
    }
}
