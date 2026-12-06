package moe.rui.webtoon.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.components.EmptyPane
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 调试日志：把 Rust 侧记下的请求逐条列出来（最新在最前）。
 *
 * 排障时最有用的是「错在哪一步」：是连不上后端、后端回了 4xx、还是取图失败。
 * 这里不做过滤和搜索 —— 只有最近 300 条，够看一次失败的前后文。
 */
@Composable
fun DebugScreen(vm: WebtoonViewModel) {
    val log by vm.debugLog.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf<Long?>(null) }
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LaunchedEffect(Unit) { vm.refreshDebugLog() }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (log.enabled) "共 ${log.entries.size} 条" else "调试模式没开",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = { vm.refreshDebugLog() }) { Text("刷新") }
            OutlinedButton(onClick = { vm.clearDebugLog() }) { Text("清空") }
        }
        HorizontalDivider()

        if (log.entries.isEmpty()) {
            EmptyPane(
                text = if (log.enabled) "还没有请求。翻几页再回来看。" else "到设置页打开「调试模式」",
                modifier = Modifier.fillMaxSize(),
            )
            return@Column
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(log.entries) { e ->
                val open = expanded == e.at
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = if (open) null else e.at }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = e.scope,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (e.ok) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = fmt.format(Date(e.at)) + " · " + e.ms + "ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (open) e.text else e.text.take(90),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (e.ok) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.error,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .padding(6.dp),
                    )
                }
                HorizontalDivider()
            }
        }
    }
}
