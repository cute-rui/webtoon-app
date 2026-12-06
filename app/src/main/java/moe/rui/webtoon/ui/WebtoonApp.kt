package moe.rui.webtoon.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import moe.rui.webtoon.ui.screens.BoardScreen
import moe.rui.webtoon.ui.screens.CorpusScreen
import moe.rui.webtoon.ui.screens.DebugScreen
import moe.rui.webtoon.ui.screens.LibraryEpisodesScreen
import moe.rui.webtoon.ui.screens.LibraryScreen
import moe.rui.webtoon.ui.screens.PreviewScreen
import moe.rui.webtoon.ui.screens.SearchScreen
import moe.rui.webtoon.ui.screens.SettingsScreen
import moe.rui.webtoon.ui.screens.TitleScreen

private data class TopItem(val route: String, val label: String, val icon: ImageVector)

private val TOP_ITEMS = listOf(
    TopItem("board", "推荐", Icons.Filled.Home),
    TopItem("search", "搜索", Icons.Filled.Search),
    TopItem("library", "本地库", Icons.Filled.List),
    TopItem("settings", "设置", Icons.Filled.Settings),
)

private fun titleFor(route: String?): String = when {
    route == null -> "Webtoon"
    route.startsWith("title") -> "作品"
    route.startsWith("preview") || route.startsWith("local") -> "阅读"
    route.startsWith("corpus") -> "语料库"
    route.startsWith("libraryEpisodes") -> "本地单集"
    route == "debug" -> "调试日志"
    route == "search" -> "搜索"
    route == "library" -> "本地库"
    route == "settings" -> "设置"
    else -> "推荐榜"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebtoonApp(vm: WebtoonViewModel) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination
    val bootError by vm.bootError.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    // 沉浸模式：阅读页上下滑动时收起外壳，向上滑/退出时恢复
    var barsVisible by remember { mutableStateOf(true) }
    val setBars: (Boolean) -> Unit = remember { { visible -> barsVisible = visible } }

    Scaffold(
        topBar = {
            AnimatedVisibility(
                visible = barsVisible,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                TopAppBar(title = { Text(titleFor(current?.route)) })
            }
        },
        bottomBar = {
            AnimatedVisibility(
                visible = barsVisible,
                enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut(),
            ) {
            NavigationBar {
                TOP_ITEMS.forEach { item ->
                    NavigationBarItem(
                        selected = current?.hierarchy?.any { it.route == item.route } == true,
                        onClick = {
                            nav.navigate(item.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(item.icon, contentDescription = item.label) },
                        label = { Text(item.label) },
                    )
                }
            }
            }
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding)) {
            if (bootError != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = bootError ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
            // 有新版时在顶部挂一条，不打断当前操作
            if (update.showBanner) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    ) {
                        Text(
                            text = buildString {
                                append("新版本 v")
                                append(update.info?.latest)
                                when {
                                    update.downloading -> append(" · 下载中…")
                                    update.readyPath != null -> append(" · 已下载")
                                    else -> append(" · 待下载")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            if (update.readyPath != null) vm.installUpdate() else vm.downloadUpdate()
                        }) {
                            Text(if (update.readyPath != null) "安装" else "下载")
                        }
                        TextButton(onClick = { vm.dismissUpdate() }) { Text("忽略") }
                    }
                }
            }
            CompositionLocalProvider(LocalImmersiveBars provides setBars) {
            NavHost(
                navController = nav,
                startDestination = "board",
                modifier = Modifier.weight(1f),
            ) {
                composable("board") {
                    BoardScreen(vm) { id -> nav.navigate("title/$id") }
                }
                composable("search") {
                    SearchScreen(vm) { id -> nav.navigate("title/$id") }
                }
                composable("library") {
                    LibraryScreen(vm) { dir ->
                        nav.navigate("libraryEpisodes/" + android.net.Uri.encode(dir))
                    }
                }
                composable("libraryEpisodes/{dir}") { entry ->
                    val dir = android.net.Uri.decode(entry.arguments?.getString("dir").orEmpty())
                    LibraryEpisodesScreen(vm, dir) { no ->
                        nav.navigate("local/" + android.net.Uri.encode(dir) + "/" + no)
                    }
                }
                composable("local/{dir}/{no}") { entry ->
                    val dir = android.net.Uri.decode(entry.arguments?.getString("dir").orEmpty())
                    val no = entry.arguments?.getString("no")?.toLongOrNull() ?: 0L
                    PreviewScreen(vm, 0L, no, localDir = dir)
                }
                composable("settings") {
                    SettingsScreen(vm) { nav.navigate("debug") }
                }
                composable("debug") { DebugScreen(vm) }
                composable("corpus/{id}") { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    LaunchedEffect(id) { vm.openCorpus(id) }
                    CorpusScreen(vm)
                }
                composable("title/{id}") { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    LaunchedEffect(id) { vm.openTitle(id) }
                    TitleScreen(
                        vm = vm,
                        onOpenCorpus = { id -> nav.navigate("corpus/" + id) },
                        onOpenPreview = { titleId, no -> nav.navigate("preview/$titleId/$no") },
                        // 已经在后端本地库的集：走本地库阅读路由，直接读磁盘原图
                        onOpenLibrary = { dir, no ->
                            nav.navigate("local/" + android.net.Uri.encode(dir) + "/" + no)
                        },
                    )
                }
                composable("preview/{id}/{no}") { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                    val no = entry.arguments?.getString("no")?.toLongOrNull() ?: 0L
                    PreviewScreen(vm, id, no)
                }
            }
            }
        }
    }
}
