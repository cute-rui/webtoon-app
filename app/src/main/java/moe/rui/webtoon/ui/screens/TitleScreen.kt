package moe.rui.webtoon.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rui.webtoon.data.EpisodeDto
import moe.rui.webtoon.data.TitleDto
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.components.Cover
import moe.rui.webtoon.ui.components.EmptyPane
import moe.rui.webtoon.ui.components.ErrorPane
import moe.rui.webtoon.ui.components.LoadingPane
import moe.rui.webtoon.ui.components.Tag

@Composable
fun TitleScreen(
    vm: WebtoonViewModel,
    onOpenCorpus: (Long) -> Unit = {},
    onOpenPreview: (Long, Long) -> Unit,
) {
    val state by vm.title.collectAsStateWithLifecycle()
    val data = state.data
    val textTr by vm.textTr.collectAsStateWithLifecycle()

    // 作品名 / 简介 / 集标题也交给后端翻译（带 titleId，用该作品的术语表）
    LaunchedEffect(data) {
        val d = data ?: return@LaunchedEffect
        val texts = buildList {
            add(d.titleName)
            add(d.synopsis)
            d.episodes.forEach { add(it.subtitle) }
        }
        vm.ensureTexts(texts, d.titleId)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        val body = Modifier.weight(1f)
        when {
            state.loading && data == null -> LoadingPane(body, "读取作品信息…")
            state.error != null -> ErrorPane(state.error ?: "加载失败", onRetry = null, modifier = body)
            data == null -> EmptyPane("没有数据", body)
            else -> LazyColumn(
                modifier = body,
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                item { TitleHeader(data, textTr) }
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(onClick = { onOpenCorpus(data.titleId) }) { Text("翻译语料库") }
                        Text(
                            text = "术语 / 句对 / 审校，可看整份 Markdown",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (!data.accessible) {
                    item {
                        Text(
                            text = "单集列表不可读取${data.note?.let { "：$it" } ?: ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                items(data.episodes, key = { it.no }) { ep ->
                    EpisodeRow(ep, textTr[ep.subtitle.trim()].orEmpty()) { onOpenPreview(data.titleId, ep.no) }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
                if (data.totalPages > 1) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = { vm.titlePage(-1) },
                                enabled = data.page > 1,
                            ) { Text("上一页") }
                            Text(
                                text = "第 ${data.page} / ${data.totalPages} 页",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = { vm.titlePage(1) },
                                enabled = data.page < data.totalPages,
                            ) { Text("下一页") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TitleHeader(data: TitleDto, textTr: Map<String, String>) {
    Column(modifier = Modifier.padding(16.dp)) {
        Row {
            Cover(
                url = data.cover,
                modifier = Modifier
                    .width(104.dp)
                    .height(144.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                val titleZh = textTr[data.titleName.trim()].orEmpty()
                Text(
                    text = titleZh.ifBlank { data.titleName },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (titleZh.isNotBlank() && titleZh != data.titleName) {
                    Text(
                        text = data.titleName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = data.author.ifBlank { "作者未知" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (data.genre.isNotBlank()) Tag(data.genre)
                    if (data.finished) Tag("已完结", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (data.dailyPass) Tag("每日券", tint = MaterialTheme.colorScheme.secondary)
                    if (data.adult) Tag("成人", tint = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "共 ${data.totalEpisodes} 话",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (data.synopsis.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = textTr[data.synopsis.trim()] ?: data.synopsis,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        AssistChip(
            onClick = { },
            label = { Text("Rust 侧已算好封面/状态/分页，这里只渲染") },
        )
    }
}

@Composable
private fun EpisodeRow(ep: EpisodeDto, translatedSubtitle: String = "", onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "${ep.no}话",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.width(52.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = translatedSubtitle.ifBlank { ep.subtitle.ifBlank { "第 ${ep.no} 话" } },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (ep.date.isNotBlank()) {
                Text(
                    text = ep.date,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        when {
            ep.charge -> Tag("付费", tint = MaterialTheme.colorScheme.error)
            ep.starScore > 0.0 -> Tag("★ %.1f".format(ep.starScore))
        }
        Spacer(Modifier.size(2.dp))
    }
}
