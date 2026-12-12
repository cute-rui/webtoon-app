package moe.rui.webtoon.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import moe.rui.webtoon.data.OcrPageDto
import moe.rui.webtoon.ui.DlState
import moe.rui.webtoon.ui.LocalImmersiveBars
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.components.EmptyPane
import moe.rui.webtoon.ui.components.ErrorPane
import moe.rui.webtoon.ui.components.LoadingPane

/** 图片自身的加载状态。Coil 回调写进来，没写到的按「加载中」算。 */
private enum class ImgState { Loading, Ok, Fail }

/**
 * 一页上盖什么。桌面端同样是这几种，不是一层黑糊上去：
 *
 * - [Loading]   图还没到：暗底 + 流动微光 + 顶部浮标（和桌面 `.pv-page.is-loading` 一致）
 * - [LoadFail]  图挂了：暗红 + 浮标，高度收窄
 * - [Reviewing] 这一窗识完了、审校还没回：蓝光遮到判定回来（不露未校准的字）
 * - [NoText]    有图但没译文（纯图页 / 失败）：轻斜纹 + 角落角标，画面照样能读
 * - [None]      还没轮到这一页：什么都不盖
 */
private enum class Overlay { None, Loading, LoadFail, Reviewing, NoText }

private val GreenTint = Color(0xFF03C75A)
private val RedTint = Color(0xFFFF5D5D)
private val BlueTint = Color(0xFF93C5FD)
private val TagBg = Color(0xE6040C08)
private val TagText = Color(0xFFE6EDF6)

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
    // 下载进度与详情页同一张表：在这里下完，退回详情页看到的就是「已存 90 张」
    val dlAll by vm.dl.collectAsStateWithLifecycle()
    val dl = dlAll[no]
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

    // 预翻译与译注互斥：预翻译开着时译注停用。两边一起跑过 —— 同一页
    // 两条路都碰一遍，请求翻倍、译文互相覆盖。开着预翻译就只剩预翻译一条路，
    // 译文照样自动画到图上（showText 取并集）。
    LaunchedEffect(preTranslate) {
        if (preTranslate && trOn) trOn = false
    }

    // 预翻译开着时后端翻译只由它触发；译注单独开着才由译注触发
    LaunchedEffect(realTitleId, no, trOn, preTranslate) {
        if (trOn || preTranslate) vm.ensureTranslation(realTitleId, no) else vm.stopTranslation()
    }
    LaunchedEffect(realTitleId, no) { vm.refreshEpisodeFiles(realTitleId, no) }

    // 手机里存了就先用本地文件：离线也能读，翻页不再等网络。
    // 按文件名里的页序号（0001.jpg）建索引，而不是拿列表下标顶 —— 中间缺一张时
    // 下标会整体错位，图就和页序号对不上了。
    val localPages: Map<Int, String> = remember(files) {
        files.files.mapNotNull { path ->
            val n = path.substringAfterLast('/').substringBefore('.').toIntOrNull()
            if (n == null || n <= 0) null
            else (n - 1) to (if (path.startsWith("file://")) path else "file://$path")
        }.toMap()
    }
    val hasLocal = localPages.isNotEmpty()
    /** 本地图与远端图地址不同，译文只能按页序号对齐 */
    val byIndex = localDir != null || hasLocal

    /** 每页图片自己的加载状态：遮罩分「图没到」和「图到了待译」两件事 */
    val imgStates = remember(realTitleId, no) { mutableStateMapOf<Int, ImgState>() }

    // 沉浸阅读：往下滑收起顶栏/底栏，往上滑恢复；离开这一页一定恢复
    val setBars = LocalImmersiveBars.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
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
            ReaderTools(
                trOn = trOn,
                trEnabled = !preTranslate,
                onToggleTr = { trOn = !trOn },
                preTranslate = preTranslate,
                onTogglePre = { preTrOverride = !preTranslate },
                fromLibrary = localDir != null,
                dl = dl,
                onDownload = { vm.downloadEpisodes(realTitleId, listOf(no)) },
                onBackTop = { scope.launch { listState.animateScrollToItem(0) } },
                status = when {
                    dl?.error != null -> "下载出错：${dl?.error}"
                    tr.error != null -> "翻译出错：${tr.error}"
                    tr.status == "loading" -> "正在问后端要译文…"
                    tr.active -> tr.detail.ifBlank {
                        "后端翻译中 ${tr.translated}/${tr.total} 页 · 第 ${(tr.translated / tr.windowSize.coerceAtLeast(1)) + 1} 窗"
                    }
                    tr.total > 0 -> "已译 ${tr.translated}/${tr.total} 页"
                    dl?.inLibrary == true -> "已在后端库：图直接读后端磁盘"
                    hasLocal -> "手机里有 ${localPages.size} 张旧副本 · 离线可读"
                    else -> "开「预翻译」让后端先译，或开「译注」边读边译"
                },
                statusIsError = dl?.error != null || tr.error != null,
            )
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
                    val url = localPages[index] ?: data.images[index]
                    // 本地图（本地库 / 已下载）的地址和远端地址不同，译文只能按「页序号」对齐
                    val pageTr = if (byIndex) tr.pageList.getOrNull(index)?.page else tr.pages[url]
                    // 「没活可干」= 已译 或 确认空白；只有韩文的页必须继续算未完成
                    fun processedAt(i: Int): Boolean =
                        tr.processedList.getOrNull(i) ?: tr.pages.containsKey(data.images.getOrNull(i))

                    // 窗口计划由后端给：第一窗从第一张未译图起，24 张连续未译页
                    val plan = tr.windows
                    val win = plan.firstOrNull { it.contains(index) }
                    val inActiveWin = win != null && plan.indexOf(win) + 1 == tr.windowIndex
                    val winReady = when {
                        tr.status == "done" -> true
                        win != null -> win.all { processedAt(it) }
                        else -> processedAt(index)
                    }
                    val img = imgStates[index] ?: ImgState.Loading
                    // 桌面端同一套判定顺序：图没到 → 图挂了 → 待译 → 校准中 → 无译文 → 贴字
                    val overlay = when {
                        !showText -> Overlay.None
                        img == ImgState.Fail -> Overlay.LoadFail
                        img != ImgState.Ok -> Overlay.Loading
                        winReady && pageTr != null -> Overlay.None
                        winReady -> Overlay.NoText
                        inActiveWin && tr.active && tr.phase == "review" -> Overlay.Reviewing
                        else -> Overlay.None
                    }
                    val note = when {
                        tr.queueNote.isNotBlank() -> tr.queueNote
                        overlay == Overlay.Reviewing -> "译文校准中…"
                        else -> "图片加载中…"
                    }
                    // 还没轮到 / 正在识图的页不压暗：只挂一枚角落角标，画面保持可读
                    val cornerTag = when {
                        !showText || winReady || img != ImgState.Ok -> null
                        tr.phase == "retry" && tr.active ->
                            "补漏 ${tr.windowPagesDone}/${tr.windowPagesTotal}"
                        inActiveWin && tr.active ->
                            "识别中 · ${tr.windowPagesDone}/${tr.windowPagesTotal}"
                        inActiveWin && tr.status == "running" -> "识别中…"
                        else -> null
                    }
                    ReaderPage(
                        index = index,
                        url = url,
                        page = if (showText && overlay == Overlay.None && winReady) pageTr else null,
                        overlay = overlay,
                        note = note,
                        cornerTag = cornerTag,
                        onImg = { st -> imgStates[index] = st },
                    )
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

/**
 * 阅读页工具栏：一排小胶囊，横向可滚。
 *
 * 之前是三个 Material FilterChip + 一段会自动收窄的说明文字，一行放不下 ——
 * 第三个一看就是「下载」，但它被挤出了屏幕，用起来像根本没有这个功能。
 * 现在改成紧凑胶囊 + 横向滚动：放得下就并排，放不下就滑，任何一项都不会消失。
 */
@Composable
private fun ReaderTools(
    trOn: Boolean,
    trEnabled: Boolean,
    onToggleTr: () -> Unit,
    preTranslate: Boolean,
    onTogglePre: () -> Unit,
    fromLibrary: Boolean,
    dl: DlState?,
    onDownload: () -> Unit,
    onBackTop: () -> Unit,
    status: String,
    statusIsError: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PvChip(
                text = if (trOn) "译注 开" else "译注 关",
                on = trOn,
                // 预翻译开着：译注停用（互斥），关掉预翻译才可点
                enabled = trEnabled,
                onClick = onToggleTr,
            )
            PvChip(text = if (preTranslate) "预翻译 开" else "预翻译 关", on = preTranslate, onClick = onTogglePre)
            // 下载的落点是后端的本地库：这一颗只反映「后端库里有没有 / 后端下到第几张」
            // 本地库阅读时图就在磁盘上；站点阅读看后端库里有没有、落没落地
            val inLibrary = fromLibrary || dl?.inLibrary == true
            val onDisk = fromLibrary || dl?.local == true
            val savedCount = dl?.saved ?: 0
            val totalCount = dl?.total ?: 0
            PvChip(
                text = when {
                    dl?.running == true ->
                        if (totalCount > 0) "下载中 $savedCount/$totalCount" else "下载中 $savedCount"
                    dl?.queued == true -> "排队中"
                    onDisk -> "已在库"
                    inLibrary -> if (totalCount > 0) "在库 $savedCount/$totalCount" else "在库"
                    else -> "下载到库"
                },
                on = onDisk && dl?.running != true,
                enabled = !onDisk && dl?.running != true && dl?.queued != true,
                onClick = onDownload,
            )
            PvChip(text = "回到顶部", on = false, onClick = onBackTop)
        }
        Text(
            text = status,
            style = MaterialTheme.typography.labelSmall,
            color = if (statusIsError) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 紧凑胶囊：比 Material FilterChip 矮一半、窄三分之一，形态贴近面板里的 ghost 按钮 */
@Composable
private fun PvChip(
    text: String,
    on: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(999.dp)
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = if (enabled) tint else tint.copy(alpha = 0.35f),
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(shape)
            .background(
                if (on) tint.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f),
            )
            .border(
                1.dp,
                if (on) tint.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                shape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    )
}

/**
 * 一页：图片 + 四种覆盖之一。
 *
 * 图和字是两层：遮罩只在「图没到」「审校未回」时压暗，其余时候只给角落角标 ——
 * 桌面端就是这么做的，画面不会被一块半透明黑糊住。
 */
@Composable
private fun ReaderPage(
    index: Int,
    url: String,
    page: OcrPageDto?,
    overlay: Overlay,
    note: String,
    cornerTag: String?,
    onImg: (ImgState) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // 图还没到时不知道高度：给个下限，避免整页塌成一条线（桌面端 min-height: 320px）
            .then(
                if (overlay == Overlay.Loading) Modifier.heightIn(min = 320.dp)
                else if (overlay == Overlay.LoadFail) Modifier.heightIn(min = 140.dp)
                else Modifier,
            ),
    ) {
        AsyncImage(
            model = url,
            contentDescription = "第 ${index + 1} 张",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth(),
            // 默认就是 Loading，只有成功/失败才需要记 —— 少一次组合期内的状态写入
            onSuccess = { onImg(ImgState.Ok) },
            onError = { onImg(ImgState.Fail) },
        )
        when (overlay) {
            Overlay.Loading -> Scrim(
                modifier = Modifier.matchParentSize(),
                base = Color(0xFF090D12).copy(alpha = 0.62f),
                sheen = Color.White,
            ) {
                Pill(text = note, tint = GreenTint)
            }
            Overlay.LoadFail -> Scrim(
                modifier = Modifier.matchParentSize(),
                base = Color(0xFF1A0808).copy(alpha = 0.72f),
                sheen = null,
            ) {
                Pill(text = "图片加载失败", tint = RedTint, spinner = false)
            }
            Overlay.Reviewing -> Scrim(
                modifier = Modifier.matchParentSize(),
                base = Color(0xFF090D12).copy(alpha = 0.66f),
                sheen = BlueTint,
                sheenAlpha = 0.16f,
            ) {
                Pill(text = note, tint = BlueTint)
            }
            Overlay.NoText -> NoTextLayer(modifier = Modifier.matchParentSize(), failed = false)
            Overlay.None -> if (page != null) OcrOverlay(page = page)
        }
        if (cornerTag != null) {
            CornerTag(
                text = cornerTag,
                tint = GreenTint,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            )
        }
    }
}

/** 暗底 + 流动微光 + 顶部浮标（桌面端的 .pv-loading / .pv-review） */
@Composable
private fun Scrim(
    modifier: Modifier,
    base: Color,
    sheen: Color?,
    sheenAlpha: Float = 0.14f,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .background(base)
            .then(if (sheen != null) Modifier.flowSheen(sheen, sheenAlpha) else Modifier)
            .padding(top = 24.dp),
        contentAlignment = Alignment.TopCenter,
        content = content,
    )
}

/** 45° 流动微光：一次扫描 1.5 秒，和面板的 pv-sheen 同节奏 */
@Composable
private fun Modifier.flowSheen(color: Color, alpha: Float): Modifier {
    val transition = rememberInfiniteTransition(label = "sheen")
    val f by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1500, easing = LinearEasing)),
        label = "sheenPhase",
    )
    return drawBehind {
        val w = size.width.coerceAtLeast(1f)
        val band = w * 0.42f
        val cx = -band + (w + band * 2f) * f
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, color.copy(alpha = alpha), Color.Transparent),
                startX = cx - band,
                endX = cx + band,
            ),
        )
    }
}

/** 浮标：深底 + 细边 + 转圈；滚动到这一页任意位置都看得见（贴在页顶） */
@Composable
private fun Pill(text: String, tint: Color, spinner: Boolean = true) {
    Row(
        modifier = Modifier
            .shadow(6.dp, RoundedCornerShape(999.dp))
            .background(TagBg, RoundedCornerShape(999.dp))
            .border(1.dp, tint.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (spinner) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                color = tint,
                strokeWidth = 2.4.dp,
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = TagText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 角落角标（识别中 / 补漏 n/m / 本页无译文） */
@Composable
private fun CornerTag(text: String, tint: Color, modifier: Modifier = Modifier) {
    val failed = tint == RedTint
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = if (failed) Color(0xFFFFE0E0) else Color(0xFFDFF7E8),
        maxLines = 1,
        modifier = modifier
            .background(TagBg, RoundedCornerShape(999.dp))
            .border(1.dp, tint.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 2.dp),
    )
}

/** 有图没译文：轻斜纹 + 右上角小角标，不挡画面（桌面端 .pv-page.no-tr） */
@Composable
private fun NoTextLayer(modifier: Modifier, failed: Boolean) {
    val tint = if (failed) RedTint else GreenTint
    Box(
        modifier = modifier
            .diagonalStripes(tint)
            .padding(8.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        CornerTag(text = if (failed) "译文失败" else "本页无译文", tint = tint)
    }
}

/** 45° 斜纹：20dp 条纹 + 20dp 留白，边界再描一圈极淡的边 */
private fun Modifier.diagonalStripes(tint: Color): Modifier = drawBehind {
    val step = 40.dp.toPx()
    val thickness = 14.dp.toPx()
    val stripe = tint.copy(alpha = if (tint == RedTint) 0.06f else 0.035f)
    var x = -size.height
    while (x < size.width + size.height) {
        drawLine(
            color = stripe,
            start = Offset(x, size.height),
            end = Offset(x + size.height, 0f),
            strokeWidth = thickness,
        )
        x += step
    }
    drawRect(color = tint.copy(alpha = 0.10f), style = Stroke(width = 1.dp.toPx()))
}

/**
 * 把后端给的译文按气泡坐标贴到图上（坐标是原图像素，按显示宽度等比缩放）。
 * 点一下气泡看韩文原文，再点回来 —— 和面板的 .ocr-box 一致。
 */
@Composable
private fun OcrOverlay(page: OcrPageDto) {
    if (page.width <= 0 || page.blocks.isEmpty()) return
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val pageW = page.width.toFloat().coerceAtLeast(1f)
        val scale = maxWidth.value / pageW          // dp / px
        val screenW = maxWidth.value                // 一页能用的宽度（dp）
        val pageHDp = page.height.toFloat() * scale
        // 贴边留白：气泡正好顶到屏幕边缘看着像被切了一刀
        val edge = 4f
        page.blocks.forEach { b ->
            val cn = b.cn?.takeIf { it.isNotBlank() } ?: return@forEach
            if (b.w <= 0 || b.h <= 0) return@forEach
            // 兜底：异常巨大的块（多半是排版误合并）不贴，免得盖住半张画
            if (page.height > 0 && b.h / page.height.toFloat() > 0.25f) return@forEach
            // 中文通常比韩文长：字号随长度收一点，并且允许换行、框随文字长高
            var fs = (b.h * scale * 0.42f).coerceIn(9f, 20f)
            fs *= when {
                cn.length > 40 -> 0.72f
                cn.length > 24 -> 0.82f
                cn.length > 12 -> 0.92f
                else -> 1f
            }
            fs = fs.coerceAtLeast(8f)

            // ---- 宽度：先算「屏幕能放下多少」，再决定框多宽 ----
            // 原来只夹到「原气泡宽 × 1.9」，靠右的气泡一长就被顶出屏幕：
            // 中文比韩文长一截，1.9 倍往往比右边剩下的空间还宽。
            val bubbleW = b.w * scale
            val maxAllowed = (screenW - 2 * edge).coerceAtLeast(24f)
            val minW = bubbleW.coerceIn(8f, maxAllowed)
            val maxW = (bubbleW * 1.9f).coerceAtMost(maxAllowed).coerceAtLeast(minW)
            // 右边放不下就往左挪，保证整块落在屏幕内（贴左边缘时退到 edge）
            val x = if (b.x * scale + maxW > screenW - edge) {
                (screenW - edge - maxW).coerceIn(0f, screenW).coerceAtLeast(edge)
            } else {
                (b.x * scale).coerceAtLeast(0f)
            }

            // ---- 竖直：中文往下长，别压到下一张图上 ----
            var y = (b.y * scale).coerceAtLeast(0f)
            if (pageHDp > 0f && maxW > 8f) {
                // 粗估行数：中文按 1em 宽、行高 1.22，够用来判断会不越界
                val lines = ((cn.length * fs) / (maxW - 6f)).toInt() + 1
                // 盒子还有「至少和原气泡一样高」的下限，估高要取两者的大值
                val estH = (lines * fs * 1.22f + 6f).coerceAtLeast(b.h * scale)
                if (y + estH > pageHDp) y = (pageHDp - estH).coerceAtLeast(0f)
            }

            var kr by remember(b.x, b.y, cn) { mutableStateOf(false) }
            val shape = RoundedCornerShape(6.dp)
            // 盒子至少和原气泡一样大、文字居中（同面板的 .ocr-box：min-width + min-height + flex center）
            Box(
                modifier = Modifier
                    .offset(x = x.dp, y = y.dp)
                    .widthIn(min = minW.dp, max = maxW.dp)
                    .defaultMinSize(minHeight = (b.h * scale).dp)
                    .shadow(4.dp, shape)
                    .background(if (kr) Color(0xF5FFF6D6) else Color(0xEDFFFFFF), shape)
                    .border(1.dp, Color(0x47000000), shape)
                    .clickable { kr = !kr }
                    .padding(horizontal = 3.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (kr) b.text.trim().ifBlank { cn } else cn,
                    fontSize = fs.sp,
                    lineHeight = (fs * 1.22f).sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    color = if (kr) Color(0xFF2B2416) else Color(0xFF14181D),
                    softWrap = true,
                )
            }
        }
    }
}
