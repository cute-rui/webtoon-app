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
import androidx.compose.runtime.LaunchedEffect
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

        // 后端识图 / 审校 / 翻译：面板那一页里跟看漫画有关的那几项
        BackendSettingsSection(vm)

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

/**
 * 后端设置：把面板「设置」里跟看漫画直接相关的那几项搬过来。
 *
 * 面板那一页还有 WebDAV、限速、worker 数等等 —— 那些属于折腾后端的人，手机上不摆。
 * 这里改完立刻对后端生效，面板刷新后看到的是同一份值（同一个 config/settings.json）。
 */
@Composable
private fun BackendSettingsSection(vm: WebtoonViewModel) {
    val state by vm.backend.collectAsStateWithLifecycle()
    val saving by vm.savingBackend.collectAsStateWithLifecycle()
    val msg by vm.backendMsg.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { vm.loadBackendSettings() }

    val data = state.data
    // 编辑用的草稿：data 换了就重置（保存成功后会拿到后端回的新值）
    var draft by remember(data) { mutableStateOf(data) }
    val d = draft
    // 非空视图：下面的控件一律读它，省得每处都写 d!!
    val cfg = d ?: moe.rui.webtoon.data.BackendSettingsDto()

    Spacer(Modifier.height(8.dp))
    HorizontalDivider()
    Text("后端识图与翻译", style = MaterialTheme.typography.titleMedium)
    Text(
        text = "和面板「设置」是同一份后端配置：这里改完，面板那边也是新值",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    when {
        state.loading && d == null -> Text("读取后端设置…", style = MaterialTheme.typography.bodySmall)
        state.error != null && d == null -> {
            Text(
                text = state.error ?: "读取失败",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedButton(
                onClick = { vm.loadBackendSettings() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("重试") }
        }
        d == null -> Unit
        else -> {
            // ---- 识图 ----
            SwitchRow(
                title = "图内识图",
                desc = "关掉则预览页不识别气泡文字（也不产生费用）",
                checked = cfg.ocr,
                onChange = { draft = cfg.copy(ocr = it) },
            )
            SwitchRow(
                title = "面板自动预翻译",
                desc = "面板打开预览就整话译完；App 阅读页用上面那颗「预翻译」",
                checked = cfg.preTranslate,
                onChange = { draft = cfg.copy(preTranslate = it) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = cfg.ocrMaxImages.toString(),
                    onValueChange = { v ->
                        v.filter { it.isDigit() }.take(2).toIntOrNull()
                            ?.let { draft = cfg.copy(ocrMaxImages = it.coerceIn(1, 50)) }
                    },
                    label = { Text("每窗张数") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = cfg.ocrConcurrency.toString(),
                    onValueChange = { v ->
                        v.filter { it.isDigit() }.take(2).toIntOrNull()
                            ?.let { draft = cfg.copy(ocrConcurrency = it.coerceIn(1, 16)) }
                    },
                    label = { Text("取图并发") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = "每窗张数按「一次往返 8 张」成批提交，24 = 3 批；取图并发只控从站点拉原图",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = cfg.ocrVisionModel,
                onValueChange = { draft = cfg.copy(ocrVisionModel = it) },
                label = { Text("识图模型（provider/model）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("识图思考强度", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 后端是自由字符串：面板/环境变量可能塞别的档，这里把它也算一个可选项
                val ocrEfforts = listOf("none", "low", "medium", "high", "max").let {
                    if (cfg.ocrEffort.isNotBlank() && cfg.ocrEffort !in it) it + cfg.ocrEffort else it
                }
                ocrEfforts.forEach { key ->
                    FilterChip(
                        selected = cfg.ocrEffort == key,
                        onClick = { draft = cfg.copy(ocrEffort = key) },
                        label = { Text(key) },
                    )
                }
            }
            Text(
                text = "只有 mistral-vibe/ 直连认这个值；auto/ 是路由组会忽略。识图不是推理题，none 最快",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // ---- 审校 ----
            SwitchRow(
                title = "每窗审校",
                desc = "一窗识完先让推理模型判对错，过了才撤遮罩",
                checked = cfg.review,
                onChange = { draft = cfg.copy(review = it) },
            )
            if (cfg.review) {
                SwitchRow(
                    title = "审校时联网查证",
                    desc = "让模型搜作品名/人名写法（更准，也慢一点、贵一点）",
                    checked = cfg.reviewWeb,
                    onChange = { draft = cfg.copy(reviewWeb = it) },
                )
                SwitchRow(
                    title = "审校回写术语表",
                    desc = "判定的译法写进这部作品的术语表，后续窗口沿用",
                    checked = cfg.reviewGlossary,
                    onChange = { draft = cfg.copy(reviewGlossary = it) },
                )
                Text("审校强度", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 后端是自由字符串：面板给 high/none，环境变量可能塞 max
                    val efforts = listOf("none", "low", "medium", "high").let {
                        if (cfg.reviewEffort.isNotBlank() && cfg.reviewEffort !in it) it + cfg.reviewEffort else it
                    }
                    efforts.forEach { key ->
                        FilterChip(
                            selected = cfg.reviewEffort == key,
                            onClick = { draft = cfg.copy(reviewEffort = key) },
                            label = { Text(key) },
                        )
                    }
                }
                OutlinedTextField(
                    value = cfg.reviewModel,
                    onValueChange = { draft = cfg.copy(reviewModel = it) },
                    label = { Text("审校模型（provider/model）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // ---- 文本翻译 ----
            SwitchRow(
                title = "标题/简介自动翻译",
                desc = "作品名、简介、集标题也走翻译",
                checked = cfg.translate,
                onChange = { draft = cfg.copy(translate = it) },
            )
            if (cfg.translate) {
                Text("翻译来源", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("auto" to "auto", "magpie" to "模型", "google" to "机翻").forEach { (key, label) ->
                        FilterChip(
                            selected = cfg.translateProvider == key,
                            onClick = { draft = cfg.copy(translateProvider = key) },
                            label = { Text(label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = cfg.translateModel,
                    onValueChange = { draft = cfg.copy(translateModel = it) },
                    label = { Text("翻译模型（provider/model）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = cfg.magpieUrl,
                onValueChange = { draft = cfg.copy(magpieUrl = it) },
                label = { Text("模型网关 magpie") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("识图与模型翻译都走它；留空则图内识图直接报错") },
            )

            Button(
                onClick = {
                    // 只提交这一屏的键：Rust 侧读出整份设置再覆盖，WebDAV/限速等不受影响
                    vm.saveBackendSettings(cfg)
                },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (saving) "保存中…" else "保存后端设置") }

            msg?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (text.startsWith("已保存")) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** 一行开关：左边标题 + 说明，右边 Switch */
@Composable
private fun SwitchRow(
    title: String,
    desc: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title)
            Text(
                text = desc,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
