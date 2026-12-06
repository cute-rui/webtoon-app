package moe.rui.webtoon.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rui.webtoon.core.Repo
import moe.rui.webtoon.core.RustBridge
import moe.rui.webtoon.ui.WebtoonViewModel

@Composable
fun SettingsScreen(vm: WebtoonViewModel, onOpenDebug: () -> Unit = {}) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val health by vm.health.collectAsStateWithLifecycle()
    val saving by vm.savingSettings.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()

    var baseUrl by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var pageLimit by remember(settings.pageLimit) { mutableStateOf(settings.pageLimit.toString()) }
    var proxyImages by remember(settings.proxyImages) { mutableStateOf(settings.proxyImages) }
    var theme by remember(settings.theme) { mutableStateOf(settings.theme) }
    var debug by remember(settings.debug) { mutableStateOf(settings.debug) }
    var preTranslate by remember(settings.preTranslate) { mutableStateOf(settings.preTranslate) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("后端", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("后端地址") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            supportingText = { Text("默认 ${Repo.DEFAULT_BASE}；手机和后端要在同一网络") },
        )
        OutlinedTextField(
            value = pageLimit,
            onValueChange = { input -> pageLimit = input.filter { it.isDigit() }.take(2) },
            label = { Text("每页条数（1~60）") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("封面/原图走后端代理")
                Text(
                    text = "关掉则手机直连 Naver CDN，可能因地域限制拿不到图",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = proxyImages, onCheckedChange = { proxyImages = it })
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("预翻译")
                Text(
                    text = "打开阅读页就让后端把这集译完，不等你开「译注」",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = preTranslate, onCheckedChange = { preTranslate = it })
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("调试模式")
                Text(
                    text = "记下每次请求的方法、地址、耗时和错误原文，可在下方直接查看",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = debug, onCheckedChange = { debug = it })
        }

        if (debug || settings.debug) {
            OutlinedButton(
                onClick = onOpenDebug,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("查看调试日志") }
        }

        Text("主题", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (key, label) ->
                FilterChip(
                    selected = theme == key,
                    onClick = { theme = key },
                    label = { Text(label) },
                )
            }
        }

        Button(
            onClick = {
                vm.saveSettings(
                    baseUrl = baseUrl,
                    pageLimit = pageLimit.toIntOrNull() ?: 24,
                    proxyImages = proxyImages,
                    theme = theme,
                    debug = debug,
                    preTranslate = preTranslate,
                )
            },
            enabled = !saving,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (saving) "保存中…" else "保存设置") }

        OutlinedButton(
            onClick = { vm.testConnection() },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("测试连接（/api/health）") }

        when {
            health.loading -> Text("连接中…", style = MaterialTheme.typography.bodySmall)
            health.error != null -> Text(
                text = health.error ?: "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            health.data != null -> Text(
                text = "在线：v${health.data?.version} · 存储 ${health.data?.storage} · 已运行 ${health.data?.uptimeSecs} 秒",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Text("更新", style = MaterialTheme.typography.titleMedium)
        Text(
            text = "当前版本 v" + vm.currentVersion,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = { vm.checkUpdate() },
            enabled = !update.checking && !update.downloading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when {
                    update.checking -> "检查中…"
                    update.downloading -> "下载中…"
                    else -> "检查更新（GitHub Release）"
                }
            )
        }
        update.info?.let { info ->
            if (info.hasUpdate) {
                Text(
                    text = "发现新版本 v" + info.latest +
                        if (info.apkSize > 0) "（" + (info.apkSize / 1024 / 1024) + " MB）" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (info.notes.isNotBlank()) {
                    Text(
                        text = info.notes.trim().take(400),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when {
                    update.downloading -> Text("正在下载安装包…", style = MaterialTheme.typography.labelSmall)
                    update.readyPath != null -> Button(
                        onClick = { vm.installUpdate() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("下载完成，点此安装") }
                    else -> Text(
                        text = "准备下载…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Text(
                    text = "已是最新版本（latest " + info.latest.ifBlank { "?" } + "）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        update.error?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(
            text = "更新走 GitHub Release：有新版会在顶部提示，下载后用系统安装器覆盖安装（同签名可保留数据）。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Text("关于", style = MaterialTheme.typography.titleMedium)
        Text(
            text = "Rust 核心：" + if (RustBridge.available) "已加载（libwebtoon_core.so）" else "未加载 —— 用 CI 产物，或本地跑 scripts/build-rust-android.sh",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = "网络、解析、设置持久化、图片地址改写、访问状态文案全部在 Rust；Compose 只画界面。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
