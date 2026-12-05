package moe.rui.webtoon.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import moe.rui.webtoon.data.LibraryItemDto
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.components.Cover
import moe.rui.webtoon.ui.components.EmptyPane
import moe.rui.webtoon.ui.components.ErrorPane
import moe.rui.webtoon.ui.components.LoadingPane
import moe.rui.webtoon.ui.components.Tag

@Composable
fun LibraryScreen(vm: WebtoonViewModel, onOpenDir: (String) -> Unit = {}) {
    val state by vm.library.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshLibrary() }

    val data = state.data
    Column(modifier = Modifier.fillMaxSize()) {
        if (data != null) {
            Text(
                text = "本地库 ${data.items.size} 部 · 共 ${data.totalHuman} · 存储 ${data.storage}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        val body = Modifier.weight(1f)
        when {
            state.loading && data == null -> LoadingPane(body, "扫描本地库…")
            state.error != null -> ErrorPane(state.error ?: "加载失败", onRetry = { vm.refreshLibrary() }, modifier = body)
            data == null || data.items.isEmpty() -> EmptyPane("还没有下载过作品", body)
            else -> LazyColumn(modifier = body) {
                items(data.items, key = { it.titleId }) { item ->
                    LibraryRow(item, onClick = { onOpenDir(item.dir) })
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}

@Composable
private fun LibraryRow(item: LibraryItemDto, onClick: () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(
            url = item.cover,
            modifier = Modifier
                .width(56.dp)
                .height(76.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.titleName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${item.author.ifBlank { "未知作者" }} · ${item.episodesDone}/${item.episodes} 话 · ${item.images} 张",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            if (item.translating) {
                Text(
                    text = "翻译中 · " + item.translateDetail.ifBlank { "准备中" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tag(item.bytesHuman)
                // 翻译覆盖：后端读 cache/urls 与 cache/ocr 算出来，点进来之前就知道还差多少
                if (item.pages > 0) {
                    val full = item.translated >= item.pages
                    Tag(
                        text = if (full) "${item.pages} 页全译" else "译 ${item.translated}/${item.pages}",
                        tint = if (full) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                    )
                } else {
                    Tag("未取原图列表", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (item.storage != "local") Tag(item.storage, tint = MaterialTheme.colorScheme.secondary)
                if (item.finished) Tag("完结", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.size(4.dp))
    }
}
