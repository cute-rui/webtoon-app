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
import moe.rui.webtoon.data.LibraryEpisodeDto
import moe.rui.webtoon.ui.EpTrState
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.components.EmptyPane
import moe.rui.webtoon.ui.components.ErrorPane
import moe.rui.webtoon.ui.components.LoadingPane
import moe.rui.webtoon.ui.components.Tag
import moe.rui.webtoon.ui.components.TagButton

/**
 * 本地库某部作品的单集列表：点一集就用本地图片打开阅读页，
 * 右边那颗胶囊补译这一话（图在磁盘上，译文在后端，两边不用碰面）。
 */
@Composable
fun LibraryEpisodesScreen(
    vm: WebtoonViewModel,
    dir: String,
    onOpenEpisode: (Long) -> Unit,
) {
    val state by vm.libEps.collectAsStateWithLifecycle()
    val trMap by vm.libTr.collectAsStateWithLifecycle()
    LaunchedEffect(dir) { vm.openLibraryDir(dir) }

    val data = state.data
    // 进来先问一遍每话的现状：本地扫盘说不出「这些页本来就是纯图」，
    // 拿它判断完成会让 97/127 的一话一直显示成没译完。
    LaunchedEffect(data) {
        val eps = data?.episodes.orEmpty()
        val tid = eps.firstOrNull()?.titleId ?: 0
        if (tid > 0 && eps.isNotEmpty()) vm.refreshTranslateStates(tid, eps.map { it.no })
    }

    // 有哪一话在译：顶部给个「不再等」，不然只能干等保险丝到期
    val busyCount = trMap.values.count { it.running || it.queued }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = dir.substringAfterLast('/'),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (busyCount > 0) {
                TagButton(
                    text = "不再等（${busyCount}话）",
                    onClick = { vm.stopWatchingTranslate() },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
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
                        TranslateChip(ep, trMap[ep.no]) { no -> vm.translateEpisodes(ep.titleId, listOf(no)) }
                        Tag("${ep.images} 张")
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}

/**
 * 一话的补译状态：点一下就开始（后端一次只跑一集，多点的会排队）。
 *
 * 完成判定优先用后端给的 settled（已译 + 确认没字的页）—— 一话里常有几页纯图，
 * 拿「有中文的页数 = 总页数」判断会永远差几页。后端还没回话时退回本地库扫出来的统计。
 */
@Composable
private fun TranslateChip(
    ep: LibraryEpisodeDto,
    st: EpTrState?,
    onTranslate: (Long) -> Unit,
) {
    // 后端已经回话（知道总页数）就以它为准，否则用本地扫出来的统计。
    // 逐话统计在 DTO 里是 Long（后端按 i64 给），这里统一收成 Int：
    // Int? 的 elvis 撞上 Long 会让推断出一个 CapturedType，字符串模板里就炸了
    val live: EpTrState? = st?.takeIf { it.total > 0 }
    val total: Int = live?.total ?: ep.pages.toInt()
    val done: Int = live?.done ?: ep.translated.toInt()
    val allDone = if (live != null) live.finished else (ep.pages > 0 && ep.translated >= ep.pages)
    val busy = st?.running == true || st?.queued == true
    val failed = !busy && st?.error != null
    val label = when {
        st?.running == true -> if (total > 0) "翻译中 ${done}/${total}" else "翻译中"
        // 排队：后端全局一次只跑一个任务，位置说清楚，用户就不会以为卡住
        st?.queued == true ->
            if (st != null && st.queuePos > 0) "排队 ${st.queuePos}/${st.queueLen}" else "排队"
        failed -> "重试"
        allDone -> "已译完"
        done > 0 -> "译 ${done}/${total}"
        else -> "翻译"
    }
    val tint = when {
        failed -> MaterialTheme.colorScheme.error
        busy -> MaterialTheme.colorScheme.tertiary
        allDone -> MaterialTheme.colorScheme.primary
        done > 0 -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.primary
    }
    TagButton(
        text = label,
        onClick = { onTranslate(ep.no) },
        tint = tint,
        // 没 titleId 就点不动：后端按 (titleId, no) 找图，缺一个都是白发请求
        enabled = !busy && total > 0 && ep.titleId > 0,
    )
}
