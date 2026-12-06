package moe.rui.webtoon.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rui.webtoon.data.EpisodeDto
import moe.rui.webtoon.data.TitleDto
import moe.rui.webtoon.ui.DlState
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
    // 已在后端本地库的集，点进去直接读磁盘原图（比现拉站点快，也不吃代理）
    onOpenLibrary: (String, Long) -> Unit = { _, _ -> },
) {
    val state by vm.title.collectAsStateWithLifecycle()
    val data = state.data
    val textTr by vm.textTr.collectAsStateWithLifecycle()
    val dl by vm.dl.collectAsStateWithLifecycle()
    val libDir by vm.libDir.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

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

    // 每进一页问一遍「哪几集已经在后端本地库里」：后端只扫磁盘，不联网。
    // 不问的话每行都只能写「下载」，已经入库的集看起来像没下过。
    LaunchedEffect(data?.titleId, data?.page) {
        val d = data ?: return@LaunchedEffect
        if (d.episodes.isNotEmpty()) vm.refreshLibraryStates(d.titleId)
    }

    // 翻页后回到顶部：否则停在上一页的滚动位置，看着像没换成新的一页
    LaunchedEffect(data?.page) {
        if ((data?.page ?: 1) > 1) listState.animateScrollToItem(0)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        val body = Modifier.weight(1f)
        when {
            // 翻页时保留旧列表（loading 但 data 还在），只在动作行转个小圈：
            // 否则每点一次「下一页」整屏先白一下，看着像没反应
            state.loading && data == null -> LoadingPane(body, "读取作品信息…")
            state.error != null && data == null -> ErrorPane(state.error ?: "加载失败", onRetry = null, modifier = body)
            data == null -> EmptyPane("没有数据", body)
            else -> LazyColumn(
                modifier = body,
                state = listState,
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                item { TitleHeader(data, textTr) }
                item {
                    TitleActions(
                        data = data,
                        loading = state.loading,
                        dl = dl,
                        onOpenCorpus = { onOpenCorpus(data.titleId) },
                        // 已在库里 / 付费的跳过：付费集上游根本没有原图，排进去只会立刻报错
                        onDownloadPage = {
                            vm.downloadEpisodes(
                                data.titleId,
                                data.episodes
                                    .filter { ep -> !ep.charge && dl[ep.no]?.local != true }
                                    .map { it.no },
                            )
                        },
                        onStopDownload = { vm.stopWatchingDownload() },
                    )
                }
                if (!data.accessible) {
                    item {
                        Text(
                            text = "单集列表不可读取" + (data.note?.let { "：$it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                // 分页上下各一份：翻完一页不用滑到最底才能点下一页
                if (data.totalPages > 1) {
                    item(key = "pager-top") {
                        PagerRow(
                            page = data.page,
                            totalPages = data.totalPages,
                            onPrev = { vm.titlePage(-1) },
                            onNext = { vm.titlePage(1) },
                        )
                    }
                }
                items(data.episodes, key = { it.no }) { ep ->
                    EpisodeRow(
                        ep = ep,
                        translatedSubtitle = textTr[ep.subtitle.trim()].orEmpty(),
                        dl = dl[ep.no],
                        locked = ep.charge,
                        onDownload = { vm.downloadEpisodes(data.titleId, listOf(ep.no)) },
                        onClick = {
                            // 已经在后端本地库里的集：直接读磁盘原图，不用再去站点现拉
                            if (dl[ep.no]?.inLibrary == true && libDir.isNotBlank()) {
                                onOpenLibrary(libDir, ep.no)
                            } else {
                                onOpenPreview(data.titleId, ep.no)
                            }
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
                if (data.totalPages > 1) {
                    item(key = "pager-bottom") {
                        PagerRow(
                            page = data.page,
                            totalPages = data.totalPages,
                            onPrev = { vm.titlePage(-1) },
                            onNext = { vm.titlePage(1) },
                        )
                    }
                }
            }
        }
    }
}

/** 语料库 / 下载本页 / 当前页码：详情页最常用的三个动作 */
@Composable
private fun TitleActions(
    data: TitleDto,
    loading: Boolean,
    dl: Map<Long, DlState>,
    onOpenCorpus: () -> Unit,
    onDownloadPage: () -> Unit,
    onStopDownload: () -> Unit,
) {
    // 「还需要下」= 没在库里，或者只在网盘、没落到磁盘上
    val pending = data.episodes.count { !it.charge && dl[it.no]?.local != true }
    val busy = data.episodes.any { dl[it.no]?.running == true || dl[it.no]?.queued == true }
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(onClick = onOpenCorpus) { Text("翻译语料库") }
            OutlinedButton(
                onClick = onDownloadPage,
                // 忙的时候也允许点：队列会跳过排队中/正在下的集，只是把还没动的补进去
                enabled = data.accessible && pending > 0,
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(6.dp))
                // 下到后端的本地库：下完这一页的集在本地库里就能直接读
                Text(if (pending > 0) "下载到库 $pending 集" else "本页已入库")
            }
            if (busy) {
                // 后端一集要一两分钟：给个「不再等」，不然只能盯着看不动的进度
                OutlinedButton(onClick = onStopDownload) { Text("不再等") }
            }
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            }
        }
        Text(
            text = if (data.totalPages > 1) {
                "第 ${data.page} / ${data.totalPages} 页 · 术语 / 句对 / 审校可导出 Markdown"
            } else {
                "术语 / 句对 / 审校，可看整份 Markdown"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** 上一页 / 下一页。页码以服务器回的为准（越界会被夹到最后一页） */
@Composable
private fun PagerRow(page: Int, totalPages: Int, onPrev: () -> Unit, onNext: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = onPrev, enabled = page > 1) { Text("上一页") }
        Text(
            text = "第 $page / $totalPages 页",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = onNext, enabled = page < totalPages) { Text("下一页") }
    }
}

/**
 * 一集在手机里的状态：没下 / 排队 / 下载中 n/m / 已存 n / 失败重试。
 *
 * 详情页之前根本没有下载入口 —— 只有进阅读页才能「存到手机」，
 * 想批量存一话得一个个点进去再退出来。这里直接放到每一行。
 */
@Composable
private fun DlChip(dl: DlState?, locked: Boolean = false, onClick: () -> Unit) {
    val running = dl?.running == true
    val queued = dl?.queued == true
    val saved = dl?.saved ?: 0
    val total = dl?.total ?: 0
    val failed = dl?.error != null
    val stored = dl?.local == true
    // 在库里但只在网盘：读得出来，只是每页要等后端去取一次
    val partial = dl?.inLibrary == true && !stored

    val label = when {
        // 付费集上游没有原图：排进队列只会立刻报错，直接标出来
        locked -> "付费"
        running -> if (total > 0) "下载中 $saved/$total" else "下载中 $saved"
        queued -> "排队"
        partial -> "在库 $saved/$total"
        failed -> "重试"
        stored -> "已在库"
        else -> "下载到库"
    }
    val tint = when {
        failed -> MaterialTheme.colorScheme.error
        running || queued -> MaterialTheme.colorScheme.secondary
        partial -> MaterialTheme.colorScheme.tertiary
        stored -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.45f), shape)
            .clickable(enabled = !locked && !running && !queued, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when {
            running || queued -> CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 1.6.dp,
                color = tint,
            )
            stored -> Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp), tint = tint)
            else -> Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(14.dp), tint = tint)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
        )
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
    }
}

@Composable
private fun EpisodeRow(
    ep: EpisodeDto,
    translatedSubtitle: String = "",
    dl: DlState? = null,
    locked: Boolean = false,
    onDownload: () -> Unit = {},
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "${ep.no}话",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.width(46.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = translatedSubtitle.ifBlank { ep.subtitle.ifBlank { "第 ${ep.no} 话" } },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (ep.date.isNotBlank()) {
                    Text(
                        text = ep.date,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // 付费/评分原来是右对齐的一整块，会把下载位挤没，收到第二行来
                if (ep.charge) Tag("付费", tint = MaterialTheme.colorScheme.error)
                if (ep.starScore > 0.0) Tag("★ %.1f".format(ep.starScore))
            }
        }
        DlChip(dl = dl, locked = locked, onClick = onDownload)
    }
}
