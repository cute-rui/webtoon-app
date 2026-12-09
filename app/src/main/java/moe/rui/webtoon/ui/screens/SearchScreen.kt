package moe.rui.webtoon.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.components.EmptyPane
import moe.rui.webtoon.ui.components.ErrorPane
import moe.rui.webtoon.ui.components.LoadingPane

@Composable
fun SearchScreen(vm: WebtoonViewModel, onOpenTitle: (Long) -> Unit) {
    val state by vm.search.collectAsStateWithLifecycle()
    val site by vm.searchSite.collectAsStateWithLifecycle()
    val textTr by vm.textTr.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    LaunchedEffect(state.data?.items) {
        state.data?.items?.takeIf { it.isNotEmpty() }?.let { vm.ensureTexts(it.map { c -> c.titleName }) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            label = { Text("搜索作品：标题 / 作者（韩文或英文）") },
            singleLine = true,
            trailingIcon = {
                TextButton(
                    onClick = { vm.search(query) },
                ) { Text("搜索") }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.search(query) }),
        )

        // 两站的作品 ID 不通用：Kakao 的 ID 在后端加了 1e9 偏移，
        // 搜索时必须说清搜哪个站，否则另一边会搜出空列表（或搜到同名的另一部）。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("naver" to "Naver", "kakao" to "Kakao").forEach { (key, label) ->
                FilterChip(
                    selected = site == key,
                    onClick = { vm.setSearchSite(key) },
                    label = { Text(label) },
                )
            }
        }

        val data = state.data
        val body = Modifier.weight(1f)
        when {
            state.loading -> LoadingPane(modifier = body, text = "搜索中…")
            state.error != null -> ErrorPane(state.error ?: "搜索失败", onRetry = { vm.search(query) }, modifier = body)
            data == null -> EmptyPane("输入关键词后回车", body)
            data.items.isEmpty() -> EmptyPane("没有找到「${data.keyword}」", body)
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = body,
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

        if (data != null && data.total > 0) {
            Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(
                    text = "共 ${data.total} 条结果",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
