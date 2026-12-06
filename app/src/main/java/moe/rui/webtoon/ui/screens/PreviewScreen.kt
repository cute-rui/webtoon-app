package moe.rui.webtoon.ui.screens

import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.FilterChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import moe.rui.webtoon.ui.LocalImmersiveBars
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.components.EmptyPane
import moe.rui.webtoon.ui.components.ErrorPane
import moe.rui.webtoon.ui.components.LoadingPane

/**
 * 长条漫画阅读：整话图片竖向无缝拼接（和面板的预览页同一套思路）。
 * 图片地址由 Rust 改成走后端代理，手机上不直连 Naver CDN。
 */
@Composable
fun PreviewScreen(vm: WebtoonViewModel, titleId: Long, no: Long, localDir: String? = null) {
    val remoteState by vm.preview.collectAsStateWithLifecycle()
    val localState by vm.localEp.collectAsStateWithLifecycle()
    LaunchedEffect(localDir, titleId, no) {
        if (localDir != null) vm.openLocalEpisode(localDir, no) else vm.openEpisode(titleId, no)
    }

    data class ReaderData(
        val titleId: Long,
        val access: String,
        val accessText: String,
        val note: String?,
        val subtitle: String,
        val images: List<String>,
    )
    val state = if (localDir != null) localState else remoteState
    val data: ReaderData? = if (localDir != null) {
        localState.data?.let {
            ReaderData(it.titleId, if (it.images.isEmpty()) "error" else "ok", "", null, it.subtitle, it.images)
        }
    } else {
        remoteState.data?.let {
            ReaderData(it.titleId, it.access, it.accessText, it.note, it.subtitle, it.images)
        }
    }
    val realTitleId = data?.titleId?.takeIf { it > 0 } ?: titleId

    val tr by vm.translate.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val files by vm.epFiles.collectAsStateWithLifecycle()
    val downloading by vm.downloading.collectAsStateWithLifecycle()
    val downloadError by vm.downloadError.collectAsStateWithLifecycle()
    var trOn by rememberSaveable { mutableStateOf(false) }
    /**
     * 本页对「预翻译」的临时覆盖：null = 跟设置走。
     * 用可空覆盖而不是布尔或运算，这样设置里开着时也能在这一页关掉。
     */
    var preTrOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val preTranslate = preTrOverride ?: settings.preTranslate
    /**
     * 译文要不要画到图上。
     *
     * 开着预翻译就一定要有字 —— 用户开它的目的就是「先把这集译好，我再看」，
     * 还要再点一次「译注」才显示，等于白点。所以这里取并集，两个开关各管一半：
     * 预翻译管「让后端干活」，译注管「我现在就要看字」。
     */
    val showText = trOn || preTranslate

    // 译注只是「显示」，预翻译是「先让后端译」。两个都想让后端干活
    LaunchedEffect(realTitleId, no, trOn, preTranslate) {
        if (trOn || preTranslate) vm.ensureTranslation(realTitleId, no) else vm.stopTranslation()
    }
    LaunchedEffect(realTitleId, no) { vm.refreshEpisodeFiles(realTitleId, no) }

    // 手机里存了图就用本地文件：离线也能读，翻页不再等网络
    val localImages = files.files.map { if (it.startsWith("file://")) it else "file://" + it }
    val useLocal = localImages.isNotEmpty()
    /** 本地图与远端图地址不同，译文只能按页序号对齐 */
    val byIndex = localDir != null || useLocal

    // 沉浸阅读：往下滑收起顶栏/底栏，往上滑恢复；离开这一页一定恢复
    val setBars = LocalImmersiveBars.current
    val listState = rememberLazyListState()
    LaunchedEffect(listState) {
        var lastIndex = 0
        var lastOffset = 0
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                val down = index > lastIndex || (index == lastIndex && offset > lastOffset + 12)
                val up = index < lastIndex || (index == lastIndex && offset < lastOffset - 12)
                if (down) setBars(false)
                if (up) setBars(true)
                lastIndex = index
                lastOffset = offset
            }
    }
    DisposableEffect(Unit) {
        onDispose {
            vm.stopTranslation()
            setBars(true)   // 回列表/详情时把菜单还回去
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (data != null && data.access == "ok" && data.images.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilterChip(
                    selected = trOn,
                    onClick = { trOn = !trOn },
                    label = { Text(if (trOn) "译注：开" else "译注：关") },
                )
                FilterChip(
                    selected = preTranslate,
                    onClick = { preTrOverride = !preTranslate },
                    label = { Text(if (preTranslate) "预翻译：开" else "预翻译：关") },
                )
                FilterChip(
                    selected = useLocal,
                    enabled = !downloading && !useLocal,
                    onClick = { vm.downloadEpisode(realTitleId, no, localDir) },
                    label = {
                        Text(
                            when {
                                downloading -> "下载中…"
                                useLocal -> "已存 ${localImages.size} 张"
                                // 本地库阅读的图本来就在服务器磁盘上，这里再点一次是
                                // 「存到手机」，不是「再下载一遍」，文案必须说清楚
                                localDir != null -> "存到手机"
                                else -> "下载"
                            }
                        )
                    },
                )
                Text(
                    text = when {
                        downloadError != null -> "下载出错：${downloadError}"
                        tr.error != null -> "翻译出错：${tr.error}"
                        tr.status == "loading" -> "正在问后端要译文…"
                        tr.active -> tr.detail.ifBlank {
                            "后端翻译中 ${tr.translated}/${tr.total} 页 · 第 ${(tr.translated / tr.windowSize.coerceAtLeast(1)) + 1} 窗"
                        }
                        tr.total > 0 -> "已译 ${tr.translated}/${tr.total} 页"
                        useLocal -> "已存本地 ${localImages.size} 张 · 离线可读"
                        else -> "点「预翻译」让后端先译，或开「译注」边读边译"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (downloadError != null || tr.error != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        val body = Modifier.weight(1f)
        when {
            state.loading -> LoadingPane(body, if (localDir != null) "读取本地图片…" else "解析原图地址…")
            state.error != null -> ErrorPane(
                message = state.error ?: "加载失败",
                onRetry = { if (localDir != null) vm.openLocalEpisode(localDir, no) else vm.openEpisode(titleId, no) },
                modifier = body,
            )
            data == null -> EmptyPane("没有数据", body)
            data.access != "ok" || data.images.isEmpty() -> ErrorPane(
                message = listOfNotNull(data.accessText, data.note).joinToString(" · "),
                modifier = body,
            )
            else -> LazyColumn(modifier = body, state = listState) {
                items(count = data.images.size) { index ->
                    val url = if (useLocal) localImages.getOrNull(index) ?: data.images[index] else data.images[index]
                    // 本地图（本地库 / 已下载）的地址和远端地址不同，译文只能按「页序号」对齐
                    val pageTr = if (byIndex) tr.pageList.getOrNull(index)?.page else tr.pages[url]
                    val pageReady = if (byIndex) tr.pageList.getOrNull(index)?.translated == true else tr.pages.containsKey(url)
                    Box(modifier = Modifier.fillMaxWidth()) {
                        AsyncImage(
                            model = url,
                            contentDescription = "第 ${index + 1} 张",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // 窗口计划由后端给：第一窗从第一张未译图起、20 张连续未译页；
                        // 这一页所在的窗全部有译文了，才渲染 + 撤遮罩。
                        val allDone = tr.status == "done"
                        val plan = tr.windows
                        val win = plan.firstOrNull { it.contains(index) }
                        // 这一页在第几窗 + 那一窗当前是「识图 12/20」还是「校准译文」
                        val winNo = if (win != null) plan.indexOf(win) + 1 else 0
                        val maskText = if (tr.queueNote.isNotBlank()) tr.queueNote else buildString {
                            if (winNo > 0 && plan.size > 1) {
                                append("第 ").append(winNo).append("/").append(plan.size).append(" 窗 · ")
                            }
                            when {
                                winNo > 0 && winNo == tr.windowIndex && tr.phase == "review" -> append("校准译文…")
                                winNo > 0 && winNo == tr.windowIndex && tr.phase == "ocr" ->
                                    append("识图 ").append(tr.windowPagesDone).append("/").append(tr.windowPagesTotal)
                                tr.phase == "retry" ->
                                    append("补漏 ").append(tr.windowPagesDone).append("/").append(tr.windowPagesTotal)
                                else -> append("等待识图…")
                            }
                        }
                        // 「处理过」= 有缓存（空页也算）；translated 只表示有中文
                        fun processedAt(i: Int): Boolean =
                            tr.processedList.getOrNull(i) ?: tr.pages.containsKey(data.images.getOrNull(i))
                        val winReady = when {
                            allDone -> true
                            win != null -> win.all { processedAt(it) }
                            else -> pageReady
                        }
                        if (showText && pageTr != null && winReady) {
                            OcrOverlay(page = pageTr)
                        } else if (showText && tr.active && !winReady) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text(maskText, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
        Text(
            text = buildString {
                append("第 ").append(no).append(" 话")
                if (!data?.subtitle.isNullOrBlank()) append(" · ").append(data?.subtitle)
                append(" · ").append(data?.images?.size ?: 0).append(" 张")
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
        )
    }
}

/** 把后端给的译文按气泡坐标贴到图上（坐标是原图像素，按显示宽度等比缩放） */
@Composable
private fun OcrOverlay(page: moe.rui.webtoon.data.OcrPageDto) {
    if (page.width <= 0 || page.blocks.isEmpty()) return
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val scale = maxWidth.value / page.width      // dp / px
        page.blocks.forEach { b ->
            val cn = b.cn?.takeIf { it.isNotBlank() } ?: return@forEach
            if (b.w <= 0 || b.h <= 0) return@forEach
            // 中文通常比韩文长：字号随长度收一点，并且允许换行、框随文字长高
            var fs = (b.h * scale * 0.42f).coerceIn(9f, 20f)
            fs *= when {
                cn.length > 40 -> 0.72f
                cn.length > 24 -> 0.82f
                cn.length > 12 -> 0.92f
                else -> 1f
            }
            fs = fs.coerceAtLeast(8f)
            Text(
                text = cn,
                fontSize = fs.sp,
                lineHeight = (fs * 1.2f).sp,
                color = androidx.compose.ui.graphics.Color(0xFF0B0F14),
                softWrap = true,
                modifier = Modifier
                    .offset(x = (b.x * scale).dp, y = (b.y * scale).dp)
                    .widthIn(min = (b.w * scale).dp, max = (b.w * scale * 1.9f).dp)
                    .background(androidx.compose.ui.graphics.Color(0xF2FFFFFF), RoundedCornerShape(4.dp))
                    .padding(horizontal = 3.dp, vertical = 2.dp),
            )
        }
    }
}
