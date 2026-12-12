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
import moe.rui.webtoon.data.BackendSettingsDto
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

/** 下载进度轮询间隔：后端任务自己跑，前端每 2 秒问一次 */
private const val DL_POLL_MS = 2_000L

/** 保险丝：最多盯多少轮（2 秒一轮，约 30 分钟） */
private const val DL_MAX_ROUNDS = 900

/** 本地库补译：每轮问一次进度（后端自己会跑，前端只是看着） */
private const val TR_POLL_MS = 3_000L

/** 保险丝：最多盯多少轮（3 秒一轮，约 25 分钟） */
private const val TR_MAX_ROUNDS = 500

/**
 * 一集在后端本地库里的状态。详情页与阅读页共用这张表（key 是集号）。
 *
 * 「下载」的落点是后端的本地库，所以这里每一格都是磁盘事实（inLibrary）
 * 或者后端任务的实时进度（running/saved/total），不是手机里的副本。
 */
data class DlState(
    /** 后端正在下这一集 */
    val running: Boolean = false,
    /** 排在前面的任务后面等 */
    val queued: Boolean = false,
    /** 后端已经下到几页 */
    val saved: Int = 0,
    /** 这一集一共几页（后端取到原图列表才知道） */
    val total: Int = 0,
    /** 后端本地库里已经有这一集：阅读能读（在网盘的页按需取） */
    val inLibrary: Boolean = false,
    val error: String? = null,
) {
    /** 整集都在后端磁盘上（网盘模式读到一半时是 false：剩下几页还在网盘） */
    val local: Boolean get() = inLibrary && total > 0 && saved >= total
}

/**
 * 本地库里某一话的补译进度。
 *
 * 后端同一部作品只允许一个补译任务，所以这里也是一条队列：点几话就排在后面，
 * 一话收工了再问下一话。running/queued 是前端自己的排队状态，
 * done/total 直接来自后端这一集的页统计。
 */
data class EpTrState(
    /** 后端正在译这一话 */
    val running: Boolean = false,
    /** 在队列里等前面的收工 */
    val queued: Boolean = false,
    /** 已出中文的页数 */
    val done: Int = 0,
    /** 没活可干的页数（已译 + 后端确认没字的页）。97 译 + 30 页纯图也算法完成 */
    val settled: Int = 0,
    /** 这一话一共多少页（0 表示还不知道） */
    val total: Int = 0,
    /** 在后端补译队列里排第几（0 = 正在跑 / 已收工 / 没排队） */
    val queuePos: Int = 0,
    /** 队列总长度 */
    val queueLen: Int = 0,
    val error: String? = null,
) {
    /** 这一话没活可干了：按 settled 算，别把「确认没字的页」当成没译 */
    val finished: Boolean
        get() = total > 0 && (if (settled > 0) settled else done) >= total
}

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

    /** 每集在后端本地库里的状态（详情页 + 阅读页共用） */
    private val _dl = MutableStateFlow<Map<Long, DlState>>(emptyMap())
    val dl: StateFlow<Map<Long, DlState>> = _dl.asStateFlow()

    /** 本地库里这部作品的目录（已在库的集直接从这里读图）；空 = 一部都没下过 */
    private val _libDir = MutableStateFlow("")
    val libDir: StateFlow<String> = _libDir.asStateFlow()

    /** 待交给后端的集（FIFO）：攒一批开一个任务，不每集单开 */
    private val dlQueue = ArrayDeque<Long>()
    private var dlWorker: Job? = null
    /** 这批任务属于哪个作品：换作品就清空队列与进度，避免集号撞车 */
    private var dlTitleId: Long = 0L

    /** 本地库每话的补译进度（key 是集号，同一部作品共用一张表） */
    private val _libTr = MutableStateFlow<Map<Long, EpTrState>>(emptyMap())
    val libTr: StateFlow<Map<Long, EpTrState>> = _libTr.asStateFlow()

    private val trQueue = ArrayDeque<Pair<Long, Long>>()   // (titleId, no)
    private var trWorker: Job? = null
    /** 表里这批进度属于哪部作品：换作品就清空，免得集号撞车 */
    private var libTrTitleId: Long = 0L

    /** 当前打开的是本地库哪个目录：译完一话要把它的单集列表重新拉一遍 */
    private var libEpsDir: String = ""

    /** 后端设置（识图 / 预翻译 / 审校 / 翻译）：改完直接对后端生效，面板与 App 共用同一份 */
    private val _backend = MutableStateFlow(UiState<BackendSettingsDto>())
    val backend: StateFlow<UiState<BackendSettingsDto>> = _backend.asStateFlow()

    private val _savingBackend = MutableStateFlow(false)
    val savingBackend: StateFlow<Boolean> = _savingBackend.asStateFlow()

    private val _backendMsg = MutableStateFlow<String?>(null)
    val backendMsg: StateFlow<String?> = _backendMsg.asStateFlow()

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

    /**
     * 搜索站点。粘进来的是 Kakao 作品/阅读页地址时自动切过去 ——
     * 手输地址的人不会再去点上面的站切换。
     */
    private val _searchSite = MutableStateFlow("naver")
    val searchSite: StateFlow<String> = _searchSite.asStateFlow()

    fun setSearchSite(site: String) {
        _searchSite.value = if (site == "kakao") "kakao" else "naver"
    }

    fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) {
            _search.value = UiState()
            return
        }
        if (q.contains("kakao.com/content/", true) || q.startsWith("kakao:", true)) {
            _searchSite.value = "kakao"
        }
        load(_search) { Repo.search(q, site = _searchSite.value) }
    }

    fun clearSearch() {
        _search.value = UiState()
    }

    // ---------------------------------------------------------------- 详情 / 预览

    fun openTitle(titleId: Long) {
        load(_title) { Repo.title(titleId) }
    }

    /**
     * 翻页：保留旧列表，只把 loading 打开。
     *
     * 走 load() 会把 data 清空，界面先整屏变白再重画 —— 加上页码看着不动，
     * 用户会以为按钮坏了。这里留着旧数据，新的一页到了再整体替换。
     */
    fun titlePage(delta: Int) {
        val current = _title.value.data ?: return
        val next = (current.page + delta).coerceIn(1, current.totalPages.coerceAtLeast(1))
        if (next == current.page) return
        _title.value = _title.value.copy(loading = true, error = null)
        viewModelScope.launch {
            runCatching { Repo.title(current.titleId, next) }
                .onSuccess { _title.value = UiState(data = it) }
                .onFailure {
                    _title.value = _title.value.copy(loading = false, error = it.message ?: "请求失败")
                }
        }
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
        // titleId=0 是「详情还没加载出来」的兜底值：放过去后端会建 0_未命名 目录、
        // 排一条什么也干不成的任务，把全局队列占住
        if (titleId <= 0 || no <= 0) return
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
    fun openLibraryDir(dir: String) {
        libEpsDir = dir
        load(_libEps) { Repo.libraryEpisodes(dir) }
    }

    /** 打开本地某一集（图片走 /files/，不联站点） */
    fun openLocalEpisode(dir: String, no: Long) = load(_localEp) { Repo.libraryEpisode(dir, no) }

    // ---------------------------------------------------------------- 离线下载 / 调试日志

    /** 手机里这一集已经存了哪几页（打开阅读页时问一次）。
     *
     * 只跟「阅读时用本地图」有关：老版本用「存到手机」下过的那几集还在磁盘上，
     * 有就直接读，不重复走网络。
     */
    fun refreshEpisodeFiles(titleId: Long, no: Long) {
        if (titleId <= 0 || no <= 0) return
        // 换集先清空：否则上一集已下载的图会被套到这一集上
        _epFiles.value = EpisodeFilesDto()
        viewModelScope.launch {
            runCatching { Repo.episodeFiles(titleId, no) }
                .onSuccess { _epFiles.value = it }
                .onFailure { /* 拉不到就按「没有本地图」处理，不打扰阅读 */ }
        }
    }

    // ---------------------------------------------------------------- 下载（进后端本地库）

    /**
     * 下载：落点是**后端的本地库**（output/<titleId>_<标题>/episodes/...），不是手机。
     *
     * 这样一份图只存在后端一处：面板、App 本地库、阅读页看到的是同一批文件，
     * 也不占手机空间。前端只负责「叫后端下」+ 盯进度 + 下完刷新列表。
     */
    fun refreshLibraryStates(titleId: Long) {
        if (titleId <= 0) return
        ensureDlTitle(titleId)
        viewModelScope.launch {
            val c = runCatching { Repo.libraryCheck(titleId) }.getOrNull() ?: return@launch
            _libDir.value = c.dir.orEmpty()
            // no → (总页数, 已落地页数)
            val inLib = c.episodes
                .filter { it.images > 0 }
                .associate { it.no to (it.images to it.local) }
            _dl.update { m ->
                val next = m.toMutableMap()
                inLib.forEach { (no, v) ->
                    val cur = next[no] ?: DlState()
                    // 正在下的集保留实时进度，只用磁盘事实把「已入库 / 已落地几张」标上
                    if (cur.running || cur.queued) return@forEach
                    next[no] = cur.copy(inLibrary = true, saved = v.second, total = v.first)
                }
                // 不在库里了（面板那边删过目录）：把「已入库」撤掉，别骗用户
                // 先取键快照：边遍历边改 map 会抛 ConcurrentModificationException
                next.keys.toList().forEach { no ->
                    val st = next[no] ?: return@forEach
                    if (st.inLibrary && !inLib.containsKey(no)) next[no] = st.copy(inLibrary = false)
                }
                next
            }
        }
    }

    /**
     * 把这几集交给后端下载。
     *
     * 队列里攒够一批只开一个任务：后端一个任务能下多集，比每集单开省掉一次「抓整份单集列表」；
     * 同一部作品的 manifest 是同一个文件，并发任务只会互相盖。
     */
    fun downloadEpisodes(titleId: Long, nos: List<Long>) {
        val todo = nos.filter { it > 0 }.distinct()
        if (titleId <= 0 || todo.isEmpty()) return
        ensureDlTitle(titleId)
        todo.forEach { no ->
            val cur = _dl.value[no]
            if (cur?.local == true) return@forEach              // 整集都在磁盘上了
            if (cur?.queued == true || cur?.running == true) return@forEach
            setDl(no) { it.copy(queued = true, error = null) }
            dlQueue.addLast(no)
        }
        if (dlWorker?.isActive != true) dlWorker = viewModelScope.launch { drainDownloads() }
    }

    /** 不再盯着下载进度（后端任务照跑，图照样进库） */
    fun stopWatchingDownload() {
        dlQueue.clear()
        dlWorker?.cancel()
        dlWorker = null
        _dl.update { m -> m.mapValues { (_, v) -> v.copy(queued = false, running = false) } }
    }

    /** 清掉这个作品的下载进度与队列（换作品时用，也方便「重来」） */
    private fun ensureDlTitle(titleId: Long) {
        if (titleId == dlTitleId) return
        dlTitleId = titleId
        dlQueue.clear()
        dlWorker?.cancel()
        dlWorker = null
        _dl.value = emptyMap()
        _libDir.value = ""
    }

    private fun setDl(no: Long, f: (DlState) -> DlState) {
        _dl.update { m -> m + (no to f(m[no] ?: DlState())) }
    }

    /** 队列工人：攒一批集交给后端，然后每 2 秒问一次任务进度 */
    private suspend fun drainDownloads() {
        while (true) {
            // 把队列里排着的集一次拿走：后端一个任务能下多集
            val batch = mutableListOf<Long>()
            while (true) {
                val no = dlQueue.removeFirstOrNull() ?: break
                batch.add(no)
            }
            if (batch.isEmpty()) break
            batch.forEach { no -> setDl(no) { it.copy(queued = false, running = true, error = null) } }

            val started = runCatching { Repo.startDownload(dlTitleId, batch) }
            val job = started.getOrNull()
            if (job == null) {
                val msg = started.exceptionOrNull()?.message ?: "后端不接受这个下载任务"
                batch.forEach { no -> setDl(no) { it.copy(running = false, error = msg) } }
                continue
            }

            var round = 0
            while (true) {
                delay(DL_POLL_MS)
                round += 1
                val v = runCatching { Repo.downloadJob(job.id) }.getOrNull()
                if (v == null) {
                    batch.forEach { no ->
                        setDl(no) { it.copy(running = false, error = "读不到下载进度（后端掉线？）") }
                    }
                    break
                }
                // 任务里每集的张数就是「下载中 42/126」的来源
                v.episodes.forEach { ep ->
                    setDl(ep.no) { cur ->
                        cur.copy(
                            running = v.running,
                            saved = ep.imagesDone,
                            total = ep.imagesTotal,
                            error = when (ep.status) {
                                "failed" -> ep.error ?: "后端下载失败"
                                "skipped" -> "后端跳过：付费或无访问权限"
                                else -> cur.error
                            },
                        )
                    }
                }
                if (v.finished) break
                if (round > DL_MAX_ROUNDS) {
                    batch.forEach { no -> setDl(no) { it.copy(running = false, error = "等太久了，先停在这") } }
                    break
                }
            }
            batch.forEach { no -> setDl(no) { it.copy(running = false) } }
            // 「到底进没进库」以磁盘为准：任务报 done 也可能有集被跳过
            refreshLibraryStates(dlTitleId)
            refreshLibrary()
        }
    }

    // ---------------------------------------------------------------- 本地库补译

    /**
     * 本地库里点某一话（或几话）补译。
     *
     * 后端是全局一条队列：一次只跑一个任务，多部作品、几话都排着。所以这里不再
     * 「一话一话地踢」—— 点几话就一次全交给后端，然后盯着每话的状态（排队第几 / 翻译中 / 已译完）。
     * 之前是前端自己串行 + 被拒就隔 15 秒重试，后端一忙就满屏「重试」，那是打架，不是进度。
     */
    fun translateEpisodes(titleId: Long, nos: List<Long>) {
        val todo = nos.filter { it > 0 }.distinct()
        if (titleId <= 0 || todo.isEmpty()) return
        if (titleId != libTrTitleId) {
            libTrTitleId = titleId
            trQueue.clear()
            _libTr.value = emptyMap()
        }
        todo.forEach { no ->
            val cur = _libTr.value[no]
            if (cur?.running == true || cur?.queued == true) return@forEach
            setEpTr(no) { it.copy(queued = true, error = null) }
            trQueue.addLast(titleId to no)
        }
        if (trWorker?.isActive != true) trWorker = viewModelScope.launch { drainTranslate() }
    }

    /**
     * 不再盯着进度（后端任务照跑，只是前端不再轮询）。
     * 后端一话要跑几分钟，退出按钮只该保证「界面不会被一直占着」。
     */
    fun stopWatchingTranslate() {
        trQueue.clear()
        trWorker?.cancel()
        trWorker = null
        _libTr.update { m -> m.mapValues { (_, v) -> v.copy(queued = false, running = false) } }
    }

    /**
     * 打开单集列表时问一遍每话的现状。
     *
     * 本地库扫出来的 translated/pages 只说「有中文的页」，说不了「这些页本来就是纯图」，
     * 所以拿它判断「已译完」会把 97/127 的一话一直显示成没译完。这里问后端各话的
     * settled，一次几毫秒；连着失败就停手（后端不在线时别把列表拖成 14 次超时）。
     */
    fun refreshTranslateStates(titleId: Long, nos: List<Long>) {
        val todo = nos.filter { it > 0 }.distinct()
        if (titleId <= 0 || todo.isEmpty()) return
        if (titleId != libTrTitleId) {
            libTrTitleId = titleId
            _libTr.value = emptyMap()
        }
        viewModelScope.launch { refreshStates(titleId, todo) }
    }

    /** 一话收工后重新扫列表，并把整部作品各话的状态拉一遍（后端可能顺手推进了别的集） */
    private suspend fun reloadAfterTranslate() {
        val dto = runCatching { Repo.libraryEpisodes(libEpsDir) }.getOrNull() ?: return
        _libEps.update { it.copy(data = dto) }
        val tid = dto.episodes.firstOrNull()?.titleId ?: libTrTitleId
        if (tid <= 0) return
        refreshStates(tid, dto.episodes.map { it.no })
    }

    /** 批量问各话状态（一话一请求，连着三次拿不到就停手：后端掉线时别把列表拖成超时） */
    private suspend fun refreshStates(titleId: Long, nos: List<Long>) {
        var fails = 0
        for (no in nos) {
            val cur = _libTr.value[no]
            if (cur?.running == true || cur?.queued == true) continue
            val d = runCatching { Repo.episodeTranslation(titleId, no) }.getOrNull()
            if (d == null) {
                fails += 1
                if (fails >= 3) break
                continue
            }
            fails = 0
            // 进列表时后端可能正在跑 / 正排着队：状态照实写回，
            // 否则离开再回来，正在跑的那一话会显示成「没动」的旧数字
            setEpTr(no) {
                it.copy(
                    running = d.status == "running",
                    queued = d.status == "queued",
                    done = d.pagesTranslated,
                    total = d.pagesTotal,
                    settled = d.pagesSettled,
                    queuePos = d.queuePosition,
                    queueLen = d.queueLength,
                )
            }
        }
    }

    private fun setEpTr(no: Long, f: (EpTrState) -> EpTrState) {
        _libTr.update { m -> m + (no to f(m[no] ?: EpTrState())) }
    }

    /** 队列工人：把攒下的几话一次交给后端，然后盯到每一话都有结果 */
    private suspend fun drainTranslate() {
        while (true) {
            val batch = mutableListOf<Long>()
            while (true) {
                val task = trQueue.removeFirstOrNull() ?: break
                batch.add(task.second)
            }
            if (batch.isEmpty()) break
            // 一次请求带全集号：后端会把同作品的多次点击并成一条任务
            val enq = runCatching { Repo.startTranslate(libTrTitleId, batch) }
            if (enq.isFailure) {
                val msg = enq.exceptionOrNull()?.message ?: "后端不接受这个翻译任务"
                batch.forEach { no -> setEpTr(no) { it.copy(queued = false, error = msg) } }
                continue
            }
            pollTranslate(libTrTitleId, batch)
        }
    }

    /**
     * 盯到每一话都有结果。
     *
     * 后端给的状态只有四种：running（在跑）/ queued（排队中，带位置）/ done（收工）/ idle（闲着）。
     * 这里再也不会「踢一脚」——排队是后端的事，前端只报状态。
     */
    private suspend fun pollTranslate(titleId: Long, nos: List<Long>) {
        val pending = nos.toMutableSet()
        var round = 0
        var fails = 0
        while (pending.isNotEmpty()) {
            delay(TR_POLL_MS)
            round += 1
            for (no in pending.toList()) {
                val out = runCatching { Repo.episodeTranslation(titleId, no) }
                val d = out.getOrNull()
                if (d == null) {
                    fails += 1
                    if (fails >= 3) {
                        pending.forEach { x ->
                            setEpTr(x) {
                                it.copy(running = false, queued = false, error = "读不到翻译进度（后端掉线？）")
                            }
                        }
                        return
                    }
                    continue
                }
                fails = 0
                setEpTr(no) {
                    it.copy(
                        running = d.status == "running",
                        queued = d.status == "queued",
                        done = d.pagesTranslated,
                        settled = d.pagesSettled,
                        total = d.pagesTotal,
                        queuePos = d.queuePosition,
                        queueLen = d.queueLength,
                        error = null,
                    )
                }
                // idle 只在真异常时出现（后端连原图都取不到，任务根本起不来）：
                // 盯 10 轮还是这个状态就报出来，别让胶囊一直转圈转到保险丝
                if (d.status == "idle" && d.pagesTotal == 0 && round >= 10) {
                    setEpTr(no) { it.copy(running = false, queued = false, error = "后端取不到这一话的图") }
                    pending.remove(no)
                }
                if (d.status == "done") pending.remove(no)
            }
            if (round >= TR_MAX_ROUNDS) {
                pending.forEach { x ->
                    setEpTr(x) { it.copy(running = false, queued = false, error = "等太久了，先停在这") }
                }
                break
            }
        }
        // 收工后把列表统计与各话状态刷一遍（后端任务是一次跑多话，顺手推进了别的集）
        reloadAfterTranslate()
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

    // ---------------------------------------------------------------- 后端设置

    fun loadBackendSettings() = load(_backend) { Repo.backendSettings() }

    /** 保存后端设置：成功后就地刷新本地这份，不必再拉一次 */
    fun saveBackendSettings(next: BackendSettingsDto) {
        if (_savingBackend.value) return
        _savingBackend.value = true
        _backendMsg.value = null
        viewModelScope.launch {
            runCatching { Repo.saveBackendSettings(next) }
                .onSuccess {
                    _backend.value = UiState(data = it)
                    _backendMsg.value = "已保存，后端立刻按新设置跑"
                }
                .onFailure { _backendMsg.value = it.message ?: "保存失败" }
            _savingBackend.value = false
        }
    }

    fun clearBackendMsg() {
        _backendMsg.value = null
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
    val note = when {
        // 还没轮到本话（后端队列里排着）
        queuePosition > 0 -> "排队中 · 第 $queuePosition 位（共 $queueLength 个任务）"
        raw != null && !mine -> "排队中 · 后端在翻第 ${raw.currentEpisode} 话"
        else -> ""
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
