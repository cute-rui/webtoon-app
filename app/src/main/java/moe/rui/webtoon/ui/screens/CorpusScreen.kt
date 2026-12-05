package moe.rui.webtoon.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rui.webtoon.data.CorpusDto
import moe.rui.webtoon.data.CorpusReviewDto
import moe.rui.webtoon.data.CorpusSentenceDto
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.components.EmptyPane
import moe.rui.webtoon.ui.components.ErrorPane
import moe.rui.webtoon.ui.components.LoadingPane
import moe.rui.webtoon.ui.components.Tag

private val CORPUS_TABS = listOf("句对", "术语", "审校", "文档")

/**
 * 翻译语料库：这部作品 persist 下来的术语 / 句对 / 审校，以及整份 Markdown 文档。
 * 数据全在后端落盘文件里（glossary.json、cache/review、cache/ocr），这里只读和渲染。
 */
@Composable
fun CorpusScreen(vm: WebtoonViewModel) {
    val state by vm.corpus.collectAsStateWithLifecycle()
    val doc by vm.corpusDoc.collectAsStateWithLifecycle()
    val data = state.data
    var tab by remember { mutableStateOf(0) }
    var keyword by remember { mutableStateOf("") }
    var epNo by remember { mutableStateOf(0L) }

    // 切到「文档」且还没取过，就拉一次整份 markdown
    LaunchedEffect(tab, data?.titleId) {
        if (tab == 3 && doc == null) vm.loadCorpusDoc()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        CorpusHeader(
            data = data,
            loading = state.loading,
            onRefresh = { vm.filterCorpus(epNo, keyword) },
        )
        TabRow(selectedTabIndex = tab) {
            CORPUS_TABS.forEachIndexed { i, name ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(name) })
            }
        }
        val body = Modifier.weight(1f)
        when {
            state.loading && data == null -> LoadingPane(body, "读取落盘语料…")
            state.error != null -> ErrorPane(
                message = state.error ?: "读取失败",
                onRetry = { vm.openCorpus((data?.titleId ?: 0L).takeIf { it > 0 } ?: epNo) },
                modifier = body,
            )
            data == null -> EmptyPane("没有语料", body)
            else -> when (tab) {
                0 -> SentenceTab(
                    vm = vm,
                    data = data,
                    body = body,
                    keyword = keyword,
                    epNo = epNo,
                    onKeyword = { keyword = it },
                    onEp = { epNo = it },
                )
                1 -> TermTab(data = data, body = body)
                2 -> ReviewTab(data = data, body = body)
                else -> DocTab(markdown = doc, body = body)
            }
        }
    }
}

@Composable
private fun CorpusHeader(data: CorpusDto?, loading: Boolean, onRefresh: () -> Unit) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = data?.titleName?.takeIf { it.isNotBlank() } ?: "翻译语料库",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRefresh, enabled = !loading) { Text("刷新") }
        }
        val d = data ?: return@Column
        val t = d.totals
        run {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                Tag(t.episodes.toString() + " 集 / " + t.pages + " 页")
                Tag("已译 " + t.translatedPages, tint = MaterialTheme.colorScheme.primary)
                Tag("句对 " + t.sentences + "（去重 " + t.pairs + "）", tint = MaterialTheme.colorScheme.secondary)
                if (t.terms > 0) Tag("术语 " + t.terms, tint = MaterialTheme.colorScheme.tertiary)
                if (t.reviews > 0) Tag("审校 " + t.reviews, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (d.dir.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = d.dir,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SentenceTab(
    vm: WebtoonViewModel,
    data: CorpusDto,
    body: Modifier,
    keyword: String,
    epNo: Long,
    onKeyword: (String) -> Unit,
    onEp: (Long) -> Unit,
) {
    var input by remember { mutableStateOf(keyword) }
    Column(modifier = body.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("搜韩文 / 中文") },
                textStyle = MaterialTheme.typography.bodySmall,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onKeyword(input) }),
            )
            TextButton(onClick = { onKeyword(input) }) { Text("搜索") }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .horizontalScroll(rememberScrollState()),
        ) {
            FilterChip(selected = epNo == 0L, onClick = { onEp(0L) }, label = { Text("全部集") })
            data.episodes.filter { it.sentences > 0 }.forEach { e ->
                FilterChip(
                    selected = epNo == e.no,
                    onClick = { onEp(if (epNo == e.no) 0L else e.no) },
                    label = { Text("第 " + e.no + " 集") },
                )
            }
        }
        val list = data.sentences
        if (list.isEmpty()) {
            EmptyPane("没有符合条件的句对", Modifier.weight(1f))
            return@Column
        }
        Text(
            text = "命中 " + (if (data.matched > 0) data.matched else list.size) + " 条" +
                (if (data.matched > list.size) "（显示前 " + list.size + " 条）" else ""),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(list, key = { s -> s.no.toString() + "-" + s.page + "-" + s.ko.take(24) }) { s ->
                SentenceRow(s)
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

@Composable
private fun SentenceRow(s: CorpusSentenceDto) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "第 " + s.no + " 集 · 第 " + s.page + " 页",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (s.changed) Tag("已改", tint = MaterialTheme.colorScheme.error)
            Tag(if (s.source == "review") "审校定稿" else s.source, tint = MaterialTheme.colorScheme.secondary)
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = s.ko,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = s.zh, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun TermTab(data: CorpusDto, body: Modifier) {
    if (data.terms.isEmpty() && data.recent.isEmpty()) {
        EmptyPane("还没有术语条目", body)
        return
    }
    LazyColumn(modifier = body) {
        if (data.terms.isNotEmpty()) {
            item {
                Text(
                    text = "术语表 · " + data.terms.size + " 条" +
                        (if (data.rev.isNotBlank()) " · 版本 " + data.rev else ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(data.terms) { t ->
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(text = t.ko, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(text = "→", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(text = t.zh, style = MaterialTheme.typography.bodyMedium)
                        if (t.pin) Tag("钉住", tint = MaterialTheme.colorScheme.primary)
                    }
                    if (t.note.isNotBlank()) {
                        Text(
                            text = t.note,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
        if (data.recent.isNotEmpty()) {
            item {
                Text(
                    text = "最近译法 · " + data.recent.size + " 组",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(data.recent) { pair ->
                val ko = pair.getOrNull(0).orEmpty()
                val zh = pair.getOrNull(1).orEmpty()
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(text = ko, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(text = zh, style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

@Composable
private fun ReviewTab(data: CorpusDto, body: Modifier) {
    if (data.reviews.isEmpty()) {
        EmptyPane("还没有审校记录", body)
        return
    }
    LazyColumn(modifier = body) {
        items(data.reviews) { r -> ReviewCard(r) }
    }
}

@Composable
private fun ReviewCard(r: CorpusReviewDto) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "第 " + r.no + " 集 · 第 " + r.page + " 页",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Tag(if (r.ok) "通过" else "有异议", tint = if (r.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            if (r.changed > 0) Tag("改 " + r.changed, tint = MaterialTheme.colorScheme.secondary)
        }
        if (r.rounds > 0 || r.ms > 0) {
            Text(
                text = r.rounds.toString() + " 轮 · " + r.tools + " 次工具 · " + r.ms + " ms",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (r.notes.isNotBlank()) {
            Text(text = r.notes, style = MaterialTheme.typography.bodySmall)
        }
        r.issues.forEach { i ->
            Text(
                text = "修正：" + i.ko + " · " + i.old + " ⇒ " + i.new + (if (i.why.isNotBlank()) "（" + i.why + "）" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (r.applied.isNotEmpty()) {
            Text(
                text = "写入术语：" + r.applied.map { it.joinToString("=") }.joinToString("、"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun DocTab(markdown: String?, body: Modifier) {
    val clip = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    val text = markdown
    if (text == null) {
        LoadingPane(body, "生成整份文档…")
        return
    }
    Column(modifier = body) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Markdown · " + text.length + " 字符",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                clip.setText(AnnotatedString(text))
                copied = true
            }) { Text(if (copied) "已复制" else "复制全文") }
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            item {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
}
