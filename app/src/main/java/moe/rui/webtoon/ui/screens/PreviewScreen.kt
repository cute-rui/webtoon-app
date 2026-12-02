package moe.rui.webtoon.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
fun PreviewScreen(vm: WebtoonViewModel, titleId: Long, no: Long) {
    val state by vm.preview.collectAsStateWithLifecycle()
    LaunchedEffect(titleId, no) { vm.openEpisode(titleId, no) }

    val data = state.data
    Column(modifier = Modifier.fillMaxSize()) {
        val body = Modifier.weight(1f)
        when {
            state.loading -> LoadingPane(body, "解析原图地址…")
            state.error != null -> ErrorPane(
                message = state.error ?: "加载失败",
                onRetry = { vm.openEpisode(titleId, no) },
                modifier = body,
            )
            data == null -> EmptyPane("没有数据", body)
            data.access != "ok" || data.images.isEmpty() -> ErrorPane(
                message = listOfNotNull(data.accessText, data.note).joinToString(" · "),
                modifier = body,
            )
            else -> LazyColumn(modifier = body) {
                items(count = data.images.size) { index ->
                    AsyncImage(
                        model = data.images[index],
                        contentDescription = "第 ${index + 1} 张",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth(),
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
