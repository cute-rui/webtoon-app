package moe.rui.webtoon.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.rui.webtoon.core.Repo
import moe.rui.webtoon.data.BoardDto
import moe.rui.webtoon.data.GlossaryDto
import moe.rui.webtoon.data.HealthDto
import moe.rui.webtoon.data.LibraryDto
import moe.rui.webtoon.data.PreviewDto
import moe.rui.webtoon.data.SearchDto
import moe.rui.webtoon.data.SettingsDto
import moe.rui.webtoon.data.TitleDto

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
    val library: StateFlow<UiState<LibraryDto>> = _library.asStateFlow()

    private val _glossary = MutableStateFlow(UiState<GlossaryDto>())
    val glossary: StateFlow<UiState<GlossaryDto>> = _glossary.asStateFlow()

    private val _savingSettings = MutableStateFlow(false)
    val savingSettings: StateFlow<Boolean> = _savingSettings.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { Repo.init(filesDir) }
                .onSuccess { _settings.value = it }
                .onFailure { _bootError.value = it.message ?: "Rust 核心初始化失败" }
            if (_bootError.value == null) refreshBoard()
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

    // ---------------------------------------------------------------- 本地库 / 任务

    fun refreshLibrary() = load(_library) { Repo.library() }

    // ---------------------------------------------------------------- 术语表

    fun openGlossary(titleId: Long) = load(_glossary) { Repo.glossary(titleId) }

    // ---------------------------------------------------------------- 设置

    fun saveSettings(baseUrl: String, pageLimit: Int, proxyImages: Boolean, theme: String) {
        _savingSettings.value = true
        viewModelScope.launch {
            runCatching { Repo.saveSettings(baseUrl, pageLimit, proxyImages, theme) }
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

    fun dismissBootError() {
        _bootError.update { null }
    }
}
