package moe.rui.webtoon.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rui.webtoon.data.CardDto
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.components.Cover
import moe.rui.webtoon.ui.components.EmptyPane
import moe.rui.webtoon.ui.components.ErrorPane
import moe.rui.webtoon.ui.components.LoadingPane
import moe.rui.webtoon.ui.components.Tag

/** 与后端 `/api/board?tab=` 的取值一一对应 */
private val BOARD_TABS = listOf(
    "ranking" to "推荐榜",
    "weekday" to "每日连载",
    "new" to "新作",
    "finished" to "完结",
    "genre" to "题材",
    "brand" to "品牌馆",
    "daily" to "日更",
)

@Composable
fun BoardScreen(vm: WebtoonViewModel, onOpenTitle: (Long) -> Unit) {
    val state by vm.board.collectAsStateWithLifecycle()
    val tab by vm.boardTab.collectAsStateWithLifecycle()
    val data = state.data
    val textTr by vm.textTr.collectAsStateWithLifecycle()

    // 标题也走后端翻译（和面板一致：中文主行 + 韩文副行）
    LaunchedEffect(data?.items) {
        data?.items?.takeIf { it.isNotEmpty() }?.let { vm.ensureTexts(it.map { c -> c.titleName }) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BOARD_TABS.forEach { (key, label) ->
                FilterChip(
                    selected = tab == key,
                    onClick = { vm.selectTab(key) },
                    label = { Text(label) },
                )
            }
        }

        val bodyModifier = Modifier.weight(1f)
        when {
            state.loading && data == null -> LoadingPane(modifier = bodyModifier, text = "正在拉榜单…")
            state.error != null -> ErrorPane(
                message = state.error ?: "加载失败",
                onRetry = { vm.refreshBoard() },
                modifier = bodyModifier,
            )
            data == null || data.items.isEmpty() -> EmptyPane("这个榜单暂时没有内容", bodyModifier)
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = bodyModifier,
            ) {
                items(data.items, key = { it.titleId }) { card ->
                    TitleGridCard(
                        card = card,
                        translatedName = textTr[card.titleName.trim()].orEmpty(),
                        onClick = { onOpenTitle(card.titleId) },
                    )
                }
            }
        }

        if (data != null && data.totalPages > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { vm.boardPage(-1) },
                    enabled = data.page > 1,
                ) { Text("上一页") }
                Text(
                    text = "第 ${data.page} / ${data.totalPages} 页 · 共 ${data.total} 部",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { vm.boardPage(1) },
                    enabled = data.page < data.totalPages,
                ) { Text("下一页") }
            }
        }
    }
}

@Composable
fun TitleGridCard(card: CardDto, translatedName: String = "", onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Cover(
            url = card.cover,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.7f),
        )
        Spacer(Modifier.height(6.dp))
        val shownName = translatedName.ifBlank { card.titleName }
        Text(
            text = shownName,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (translatedName.isNotBlank() && translatedName != card.titleName) {
            Text(
                text = card.titleName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = listOf(card.author, card.genre).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (card.starScore > 0.0) Tag("★ %.2f".format(card.starScore))
            if (card.new) Tag("新", tint = MaterialTheme.colorScheme.secondary)
            if (card.finished) Tag("完", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
