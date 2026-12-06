package moe.rui.webtoon.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import androidx.core.content.FileProvider
import moe.rui.webtoon.BuildConfig
import moe.rui.webtoon.core.Repo
import moe.rui.webtoon.data.BoardDto
import moe.rui.webtoon.data.CorpusDto
import moe.rui.webtoon.data.DebugLogDto
import moe.rui.webtoon.data.EpisodeFilesDto
import moe.rui.webtoon.data.GlossaryDto
import moe.rui.webtoon.data.HealthDto
import moe.rui.webtoon.data.LibraryDto
import moe.rui.webtoon.data.PreviewDto
import moe.rui.webtoon.data.SearchDto
import moe.rui.webtoon.data.SettingsDto
import moe.rui.webtoon.data.LibraryEpisodesDto
import moe.rui.webtoon.data.LocalEpisodeDto
import moe.rui.webtoon.data.OcrPageDto
import moe.rui.webtoon.data.TitleDto
import moe.rui.webtoon.data.UpdateInfoDto

/** 离线下载一批多少张：一次 8 张，回来就刷新「已存 n/总数」 */
private const val DOWNLOAD_BATCH = 8

/** 保险丝：最多循环多少批（一集 1000 张也就 125 批，够用） */
private const val DOWNLOAD_MAX_ROUNDS = 400

/** 三态：加载中 / 成功 / 失败。UI 只按这个渲染，不再各自造轮子。 */
data class UiState<T>(
    val loading: Boolean = false,
    val data: T? = null,
    val error: String? = null,
) {
    val isEmpty: Boolean get() = !loading && error == null && data == null
}

/**
 * 唯一的状态持有者。
 *
 * 这里刻意不做任何数据加工：排序、地址改写、体积文案、访问状态全在 Rust 侧算好，
 * ViewModel 只负责「调 Rust → 把结果放进 StateFlow → 把异常变成可读文案」。
 */
class WebtoonViewModel(app: Application) : AndroidViewModel(app) {

    private val filesDir: String = app.filesDir.absolutePath

    private val _bootError = MutableStateFlow<String?>(null)
    val bootError: StateFlow<String?> = _bootError.asStateFlow()

    private val _settings = MutableStateFlow(SettingsDto())
    val settings: StateFlow<SettingsDto> = _settings.asStateFlow()

    private val _health = MutableStateFlow(UiState<HealthDto>())
    val health: StateFlow<UiState<HealthDto>> = _health.asStateFlow()

    private val _board = MutableStateFlow(UiState<BoardDto>())
    val board: StateFlow<UiState<BoardDto>> = _board.asStateFlow()

    private val _boardTab = MutableStateFlow("ranking")
    val boardTab: StateFlow<String> = _boardTab.asStateFlow()

    private val _boardPage = MutableStateFlow(1)
    val boardPage: StateFlow<Int> = _boardPage.asStateFlow()

    private val _search = MutableStateFlow(UiState<SearchDto>())
    val search: StateFlow<UiState<SearchDto>> = _search.asStateFlow()

    private val _title = MutableStateFlow(UiState<TitleDto>())
    val title: StateFlow<UiState<TitleDto>> = _title.asStateFlow()

    private val _preview = MutableStateFlow(UiState<PreviewDto>())
    val preview: StateFlow<UiState<PreviewDto>> = _preview.asStateFlow()

    private val _library = MutableStateFlow(UiState<LibraryDto>())
    /** 本地库：选中作品的单集列表 */
    private val _libEps = MutableStateFlow(UiState<LibraryEpisodesDto>())
    val libEps: StateFlow<UiState<LibraryEpisodesDto>> = _libEps.asStateFlow()
    /** 本地库：正在读的那一集（图片地址来自后端磁盘） */
    private val _localEp = MutableStateFlow(UiState<LocalEpisodeDto>())
    val localEp: StateFlow<UiState<LocalEpisodeDto>> = _localEp.asStateFlow()
    val library: StateFlow<UiState<LibraryDto>> = _library.asStateFlow()

    private val _glossary = MutableStateFlow(UiState<GlossaryDto>())
    val glossary: StateFlow<UiState<GlossaryDto>> = _glossary.asStateFlow()

    /** 翻译语料库：当前这部（术语 / 句对 / 审校） */
    private val _corpus = MutableStateFlow(UiState<CorpusDto>())
    val corpus: StateFlow<UiState<CorpusDto>> = _corpus.asStateFlow()

    /** 语料库文档（Markdown 原文），进「文档」页才拉 */
    private val _corpusDoc = MutableStateFlow<String?>(null)
    val corpusDoc: StateFlow<String?> = _corpusDoc.asStateFlow()

    /** 手机里这一集已下载的图片（空 = 没下载，阅读时走网络） */
    private val _epFiles = MutableStateFlow(EpisodeFilesDto())
    val epFiles: StateFlow<EpisodeFilesDto> = _epFiles.asStateFlow()

    private val _downloading = MutableStateFlow(false)
    val downloading: StateFlow<Boolean> = _downloading.asStateFlow()

    private val _downloadError = MutableStateFlow<String?>(null)
    val downloadError: StateFlow<String?> = _downloadError.asStateFlow()

    /** 调试日志（开关关着时 entries 为空） */
    private val _debugLog = MutableStateFlow(DebugLogDto())
    val debugLog: StateFlow<DebugLogDto> = _debugLog.asStateFlow()

    private var corpusTitleId: Long = 0L

    /** 文本翻译缓存（原文 → 中文），标题/简介/集标题都查它 */
    private val _textTr = MutableStateFlow<Map<String, String>>(emptyMap())
    val textTr: StateFlow<Map<String, String>> = _textTr.asStateFlow()
    private val textPending = mutableSetOf<String>()

    /**
     * 把一批韩文交给后端翻译；已经译过的、正在译的都会跳过。
     * 后端带 titleId 时会用上该作品的术语表，保证人名/称谓和图片译文一致。
     */
    fun ensureTexts(texts: List<String>, titleId: Long? = null) {
        val todo = texts
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .filter { !_textTr.value.containsKey(it) && !textPending.contains(it) }
        if (todo.isEmpty()) return
        textPending.addAll(todo)
        viewModelScope.launch {
            runCatching { Repo.translate(todo.take(60), titleId) }
                .onSuccess { got -> _textTr.update { it + got } }
            textPending.removeAll(todo.toSet())
        }
    }

    /** 图内译注：后端算好的译文 + 进度（App 只负责触发和画） */
    private val _translate = MutableStateFlow(TranslateState())
    val translate: StateFlow<TranslateState> = _translate.asStateFlow()
    private var trJob: Job? = null
    private var plan: List<List<Int>> = emptyList()

    private val _savingSettings = MutableStateFlow(false)
    val savingSettings: StateFlow<Boolean> = _savingSettings.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { Repo.init(filesDir) }
                .onSuccess { _settings.value = it }
                .onFailure { _bootError.value = it.message ?: "Rust 核心初始化失败" }
            if (_bootError.value == null) {
                refreshBoard()
                // 启动时静默查一次 GitHub release：有新版只在顶上挂一条提示，不打扰
                checkUpdate(silent = true)
            }
        }
    }

    private fun <T> load(target: MutableStateFlow<UiState<T>>, block: suspend () -> T) {
        target.value = UiState(loading = true)
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { target.value = UiState(data = it) }
                .onFailure { target.value = UiState(error = it.message ?: "请求失败") }
        }
    }

    // ---------------------------------------------------------------- 榜单

    fun selectTab(tab: String) {
        if (_boardTab.value == tab) return
        _boardTab.value = tab
        _boardPage.value = 1
        refreshBoard()
    }

    fun refreshBoard() {
        val tab = _boardTab.value
        val page = _boardPage.value
        val limit = _settings.value.pageLimit
        load(_board) { Repo.board(tab = tab, page = page, limit = limit) }
    }

    fun boardPage(delta: Int) {
        val next = (_boardPage.value + delta).coerceAtLeast(1)
        if (next == _boardPage.value) return
        _boardPage.value = next
        refreshBoard()
    }

    // ---------------------------------------------------------------- 搜索

    fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) {
            _search.value = UiState()
            return
        }
        load(_search) { Repo.search(q) }
    }

    fun clearSearch() {
        _search.value = UiState()
    }

    // ---------------------------------------------------------------- 详情 / 预览

    fun openTitle(titleId: Long) {
        load(_title) { Repo.title(titleId) }
    }

    fun titlePage(delta: Int) {
        val current = _title.value.data ?: return
        val next = (current.page + delta).coerceIn(1, current.totalPages.coerceAtLeast(1))
        if (next == current.page) return
        load(_title) { Repo.title(current.titleId, next) }
    }

    fun openEpisode(titleId: Long, no: Long) {
        load(_preview) { Repo.episode(titleId, no) }
    }

    // ---------------------------------------------------------------- 图内译注（后端翻译）

    /**
     * 打开阅读页并开启「译注」时调用：
     *   1. 先问后端这一集译了多少（读缓存，不花钱）；
     *   2. 没译完就让后端开始（前端只发一个触发请求，真正的识图/审校都在后端）；
     *   3. 每 2 秒拉一次进度，把已经好的页面塞进状态里，UI 直接画。
     */
    fun ensureTranslation(titleId: Long, no: Long) {
        if (trJob?.isActive == true) return
        plan = emptyList()
        trJob = viewModelScope.launch {
            _translate.value = TranslateState(active = true, status = "loading")
            val first = runCatching { Repo.episodeTranslation(titleId, no) }.getOrNull()
            if (first != null) {
                plan = first.windows
                _translate.value = first.toState(active = first.status != "done", ep = no)
                if (first.status == "done") return@launch
            }
            // 同一部作品只允许一个补译任务在跑：别的集在跑时触发会被拒。
            // 那不是错误，是排队 —— 挂上进度等着，等它收工再自动接手本集。
            runCatching { Repo.startEpisodeTranslation(titleId, no) }
            var lastKick = System.currentTimeMillis()
            repeat(360) {                       // 最多盯 12 分钟
                delay(2000)
                val d = runCatching { Repo.episodeTranslation(titleId, no) }
                    .getOrElse { e ->
                        _translate.value = _translate.value.copy(active = false, error = e.message ?: "读取译文失败")
                        return@launch
                    }
                _translate.value = d.toState(active = d.status != "done", ep = no).copy(
                    // 后端每轮只回「剩余未译」的窗，这里保留触发时抓的完整计划
                    windows = plan.ifEmpty { d.windows },
                )
                if (d.status == "done") return@launch
                // 没任何任务在跑（别的集跑完了 / 排队没排上）：隔 15 秒再踢一次，直到轮到本集
                if (d.status == "idle" && System.currentTimeMillis() - lastKick > 15_000) {
                    lastKick = System.currentTimeMillis()
                    runCatching { Repo.startEpisodeTranslation(titleId, no) }
                }
            }
        }
    }

    fun stopTranslation() {
        trJob?.cancel()
        trJob = null
        _translate.value = TranslateState()
    }

    // ---------------------------------------------------------------- 本地库 / 任务

    fun refreshLibrary() = load(_library) { Repo.library() }

    /** 点开本地库某部作品：拉它的单集列表 */
    fun openLibraryDir(dir: String) = load(_libEps) { Repo.libraryEpisodes(dir) }

    /** 打开本地某一集（图片走 /files/，不联站点） */
    fun openLocalEpisode(dir: String, no: Long) = load(_localEp) { Repo.libraryEpisode(dir, no) }

    // ---------------------------------------------------------------- 离线下载 / 调试日志

    /** 手机里这一集已经存了哪几页（打开阅读页时问一次） */
    fun refreshEpisodeFiles(titleId: Long, no: Long) {
        if (titleId <= 0 || no <= 0) return
        // 换集先清空：否则上一集已下载的图会被套到这一集上
        _epFiles.value = EpisodeFilesDto()
        viewModelScope.launch {
            runCatching { Repo.episodeFiles(titleId, no) }
                .onSuccess { _epFiles.value = it }
                .onFailure { /* 拉不到就按「没下载」处理，不打扰阅读 */ }
        }
    }

    /** 下载这一集的所有图片（已存在的跳过），完成后切成本地图片显示 */
    fun downloadEpisode(titleId: Long, no: Long, titleDir: String? = null) {
        if (titleId <= 0 || no <= 0) return
        if (_downloading.value) return
        _downloading.value = true
        _downloadError.value = null
        viewModelScope.launch {
            // 拆批下载：一集一百来张，整段干等没有任何进度；每批回来刷一次「已存 n/总数」
            runCatching {
                var round = 0
                while (true) {
                    val d = Repo.downloadEpisode(titleId, no, titleDir, limit = DOWNLOAD_BATCH)
                    _epFiles.value = d
                    if (d.downloaded <= 0) break          // 剩下的之前就都在本地
                    if (d.total > 0 && d.count >= d.total) break
                    // 后端一直说「下了几张」但数量不涨的话，别无限转下去
                    round += 1
                    if (round > DOWNLOAD_MAX_ROUNDS) break
                }
            }
                .onFailure { _downloadError.value = it.message ?: "下载失败" }
            _downloading.value = false
        }
    }

    fun refreshDebugLog() {
        viewModelScope.launch {
            runCatching { Repo.debugLog() }
                .onSuccess { _debugLog.value = it }
                .onFailure { _debugLog.value = _debugLog.value.copy(entries = emptyList()) }
        }
    }

    fun clearDebugLog() {
        viewModelScope.launch {
            runCatching { Repo.clearDebugLog() }.onSuccess { _debugLog.value = it }
        }
    }

    // ---------------------------------------------------------------- 术语表

    fun openGlossary(titleId: Long) = load(_glossary) { Repo.glossary(titleId) }

    // ---------------------------------------------------------------- 翻译语料库

    /** 打开某部作品的语料库（默认全部集、不筛关键词） */
    fun openCorpus(titleId: Long) {
        corpusTitleId = titleId
        _corpusDoc.value = null
        load(_corpus) { Repo.corpus(titleId) }
    }

    /** 换集号 / 关键词重查（关键词为空 = 不筛） */
    fun filterCorpus(no: Long, keyword: String) {
        val id = corpusTitleId.takeIf { it > 0 } ?: (_corpus.value.data?.titleId ?: 0L)
        if (id <= 0) return
        corpusTitleId = id
        load(_corpus) { Repo.corpus(id, no, keyword.trim().ifBlank { null }) }
    }

    /** 取整份 Markdown 文档（「文档」页首次进入时调一次） */
    fun loadCorpusDoc() {
        val id = corpusTitleId.takeIf { it > 0 } ?: (_corpus.value.data?.titleId ?: 0L)
        if (id <= 0 || _corpusDoc.value != null) return
        viewModelScope.launch {
            runCatching { Repo.corpusDoc(id) }
                .onSuccess { _corpusDoc.value = it.markdown }
                .onFailure { _corpusDoc.value = "生成失败：" + (it.message ?: "未知错误") }
        }
    }

    // ---------------------------------------------------------------- 设置

    fun saveSettings(
        baseUrl: String,
        pageLimit: Int,
        proxyImages: Boolean,
        theme: String,
        debug: Boolean,
        preTranslate: Boolean,
    ) {
        _savingSettings.value = true
        viewModelScope.launch {
            runCatching { Repo.saveSettings(baseUrl, pageLimit, proxyImages, theme, debug, preTranslate) }
                .onSuccess {
                    _settings.value = it
                    _boardPage.value = 1
                    refreshBoard()
                }
                .onFailure { _bootError.value = it.message ?: "保存失败" }
            _savingSettings.value = false
        }
    }

    fun testConnection() {
        _health.value = UiState(loading = true)
        viewModelScope.launch {
            runCatching { Repo.health() }
                .onSuccess { _health.value = UiState(data = it) }
                .onFailure { _health.value = UiState(error = it.message ?: "连接失败") }
        }
    }

    // ---------------------------------------------------------------- 自更新（GitHub Release）

    /** 「忽略这一版」要跨重启记住，否则每次开屏又弹同一条 */
    private val prefs = app.getSharedPreferences("update", android.content.Context.MODE_PRIVATE)

    private val _update = MutableStateFlow(
        UpdateState(dismissedFor = prefs.getString("dismissedFor", null))
    )
    val update: StateFlow<UpdateState> = _update.asStateFlow()

    /** 当前安装版本（CI 用 tag 注入的 versionName） */
    val currentVersion: String = runCatching { BuildConfig.VERSION_NAME }.getOrNull() ?: "0.0.0"

    /**
     * 查 GitHub 最新 release。
     * @param silent 启动时静默检查：出错不留错误提示，避免网络不好时一开屏就红一片
     */
    fun checkUpdate(silent: Boolean = false) {
        if (_update.value.checking || _update.value.downloading) return
        _update.update { it.copy(checking = true, error = null) }
        viewModelScope.launch {
            runCatching { Repo.checkUpdate(currentVersion) }
                .onSuccess { info ->
                    _update.update { it.copy(checking = false, info = info, error = null) }
                    // 有新版就顺手把包下下来，用户点「安装」时不用等
                    if (info.hasUpdate && _update.value.readyPath == null) downloadUpdate()
                }
                .onFailure { e ->
                    _update.update {
                        it.copy(checking = false, error = if (silent) it.error else (e.message ?: "检查更新失败"))
                    }
                }
        }
    }

    /** 下载最新 APK 到 cacheDir/update/，完成后 readyPath 有值 */
    fun downloadUpdate() {
        val info = _update.value.info ?: return
        if (info.apkUrl.isBlank() || _update.value.downloading) return
        _update.update { it.copy(downloading = true, error = null) }
        viewModelScope.launch {
            val dir = File(getApplication<Application>().cacheDir, "update").apply { mkdirs() }
            // 一次只留一个包，避免缓存越堆越多
            dir.listFiles()?.forEach { if (it.name.endsWith(".apk") && it.name != "webtoon-${info.latest}.apk") it.delete() }
            val target = File(dir, "webtoon-${info.latest}.apk")
            runCatching { Repo.downloadUpdate(info.apkUrl, target.absolutePath) }
                .onSuccess { res ->
                    _update.update {
                        it.copy(
                            downloading = false,
                            readyPath = res.path.ifBlank { target.absolutePath },
                            readyBytes = res.bytes,
                        )
                    }
                }
                .onFailure { e ->
                    _update.update { it.copy(downloading = false, error = e.message ?: "下载失败") }
                }
        }
    }

    /**
     * 拉起系统安装器。Android 8+ 必须先允许本应用「安装未知应用」，
     * 没允许就先把用户送到那个开关页，回来后点一次即可。
     */
    fun installUpdate() {
        val ctx = getApplication<Application>()
        val path = _update.value.readyPath
        if (path.isNullOrBlank() || !File(path).exists()) {
            _update.update { it.copy(error = "安装包还没下载好") }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            _update.update { it.copy(error = "请先允许「安装未知应用」，再回来点一次安装") }
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", File(path))
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }.onFailure { e ->
            _update.update { it.copy(error = e.message ?: "拉起安装器失败") }
        }
    }

    /** 忽略这一版（下次启动不再提示，除非有更高版本） */
    fun dismissUpdate() {
        val latest = _update.value.info?.latest ?: return
        prefs.edit().putString("dismissedFor", latest).apply()
        _update.update { it.copy(dismissedFor = latest) }
    }

    fun dismissBootError() {
        _bootError.update { null }
    }
}

/** 图内译注的状态：pages 的 key 是图片 URL，和阅读页的 data-url 对得上 */
data class TranslateState(
    val active: Boolean = false,
    val status: String = "idle",
    val total: Int = 0,
    val translated: Int = 0,
    /** 一窗多少张（后端给） */
    val windowSize: Int = 20,
    /** 窗口计划（页序号分组），从第一张未译图起每 20 张连续未译页一窗 */
    val windows: List<List<Int>> = emptyList(),
    /** 按页序号排列的原始译文条目（本地阅读时用它对齐图片） */
    val pageList: List<moe.rui.webtoon.data.EpisodePageDto> = emptyList(),
    /** 按页序号的「已处理」标记（有缓存即 true，空页也算） */
    val processedList: List<Boolean> = emptyList(),
    val pages: Map<String, OcrPageDto> = emptyMap(),
    val error: String? = null,
    /** 下面这些来自后端补译任务：哪一集哪一窗、窗内识到第几张、是不是在审校、发了多少请求 */
    val phase: String = "",
    val windowIndex: Int = 0,
    val windowTotal: Int = 0,
    val windowPagesDone: Int = 0,
    val windowPagesTotal: Int = 0,
    val requestsSent: Int = 0,
    val requestsPlanned: Int = 0,
    /** 后端拼好的一句话进度（「第 1/2 集 · 第 3/7 窗 · 识图 12/20 · 已发 13/210 个请求」） */
    val detail: String = "",
    /** 后端正在翻别的集时，本集在排队 —— 这句话直接贴在遮罩上 */
    val queueNote: String = "",
)

private fun moe.rui.webtoon.data.EpisodeTranslationDto.toState(active: Boolean, ep: Long) = run {
    // 任务是作品级的，一次只跑一集：progress 里的窗号、请求数属于「正在跑的那一集」，
    // 不是本集就当没有（否则本集遮罩上会挂着别人那集的窗号），只留一句排队提示。
    val raw = progress
    val mine = raw != null && (raw.currentEpisode == 0L || raw.currentEpisode == ep)
    val note = if (raw != null && !mine) {
        "排队中 · 后端在翻第 ${raw.currentEpisode} 话"
    } else {
        ""
    }
    val p = if (mine) raw else null
    TranslateState(
        active = active,
        status = status,
        total = pagesTotal,
        translated = pagesTranslated,
        windowSize = windowSize,
        windows = windows,
        pageList = pages,
        // 「没活可干」而不是「有缓存」：只剩韩文没中文的页（tesseract 留下的）
        // 必须继续算未完成，否则遮罩会被撤掉、用户看到的却是空白
        processedList = pages.map { it.settled || it.translated },
        pages = pageMap(),
        phase = p?.phase ?: "",
        windowIndex = p?.windowIndex ?: 0,
        windowTotal = p?.windowTotal ?: 0,
        windowPagesDone = p?.windowPagesDone ?: 0,
        windowPagesTotal = p?.windowPagesTotal ?: 0,
        requestsSent = p?.requestsSent ?: 0,
        requestsPlanned = p?.requestsPlanned ?: 0,
        detail = if (note.isNotBlank()) note else p?.detail ?: "",
        queueNote = note,
    )
}

/** 自更新状态 */
data class UpdateState(
    val checking: Boolean = false,
    val info: UpdateInfoDto? = null,
    val downloading: Boolean = false,
    /** 下载好的本地 APK 路径 */
    val readyPath: String? = null,
    val readyBytes: Long = 0,
    val error: String? = null,
    /** 用户点了「忽略」的版本号 */
    val dismissedFor: String? = null,
) {
    /** 值不值得在界面顶部挂提示 */
    val showBanner: Boolean
        get() = info?.hasUpdate == true && info.latest != dismissedFor
}
