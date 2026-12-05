package moe.rui.webtoon.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.components.EmptyPane
import moe.rui.webtoon.ui.components.ErrorPane
import moe.rui.webtoon.ui.components.LoadingPane
import moe.rui.webtoon.ui.components.Tag

/** 本地库某部作品的单集列表：点一集就用本地图片打开阅读页 */
@Composable
fun LibraryEpisodesScreen(
    vm: WebtoonViewModel,
    dir: String,
    onOpenEpisode: (Long) -> Unit,
) {
    val state by vm.libEps.collectAsStateWithLifecycle()
    LaunchedEffect(dir) { vm.openLibraryDir(dir) }

    val data = state.data
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = dir.substringAfterLast('/'),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val body = Modifier.weight(1f)
        when {
            state.loading && data == null -> LoadingPane(body, "扫描本地单集…")
            state.error != null -> ErrorPane(state.error ?: "读取失败", onRetry = { vm.openLibraryDir(dir) }, modifier = body)
            data == null || data.episodes.isEmpty() -> EmptyPane("这部作品本地没有图片", body)
            else -> LazyColumn(modifier = body) {
                items(data.episodes, key = { it.no }) { ep ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenEpisode(ep.no) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("${ep.no}话", style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = ep.name.trimStart { it.isDigit() || it == '_' },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (ep.pages > 0) {
                            Tag(
                                text = "译 ${ep.translated}/${ep.pages}",
                                tint = if (ep.translated >= ep.pages) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.secondary,
                            )
                        }
                        Tag("${ep.images} 张")
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}
