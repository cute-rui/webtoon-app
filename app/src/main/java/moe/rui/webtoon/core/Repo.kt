package moe.rui.webtoon.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import moe.rui.webtoon.data.BoardDto
import moe.rui.webtoon.data.CorpusDocDto
import moe.rui.webtoon.data.CorpusDto
import moe.rui.webtoon.data.BackendSettingsDto
import moe.rui.webtoon.data.CorpusTitlesDto
import moe.rui.webtoon.data.DownloadJobDto
import moe.rui.webtoon.data.DebugLogDto
import moe.rui.webtoon.data.EpisodeFilesDto
import moe.rui.webtoon.data.EpisodeTranslationDto
import moe.rui.webtoon.data.LibraryEpisodesDto
import moe.rui.webtoon.data.LocalEpisodeDto
import moe.rui.webtoon.data.GlossaryDto
import moe.rui.webtoon.data.HealthDto
import moe.rui.webtoon.data.JobDto
import moe.rui.webtoon.data.LibraryCheckDto
import moe.rui.webtoon.data.LibraryDto
import moe.rui.webtoon.data.PreviewDto
import moe.rui.webtoon.data.SearchDto
import moe.rui.webtoon.data.SettingsDto
import moe.rui.webtoon.data.TitleDto
import moe.rui.webtoon.data.UpdateInfoDto

class RepoException(message: String) : Exception(message)

/**
 * Kotlin 侧唯一碰网络的地方 —— 其实它不碰网络，只是把调用翻译成 Rust 的方法名，
 * 再把信封拆开。真正的 HTTP、解析、缓存、地址改写都在 Rust 里。
 */
object Repo {
    const val DEFAULT_BASE = "http://192.168.0.100:8787"

    @PublishedApi
    internal val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
    }

    private suspend fun callRaw(method: String, args: JsonObject = buildJsonObject { }): String =
        withContext(Dispatchers.IO) { RustBridge.call(method, args.toString()) }

    @PublishedApi
    internal inline fun <reified T> parse(text: String): T {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw RepoException("Rust 返回的不是 JSON：${text.take(120)}") }
        val ok = root["ok"]?.jsonPrimitive?.booleanOrNull ?: false
        if (!ok) {
            throw RepoException(root["error"]?.jsonPrimitive?.contentOrNull ?: "未知错误（返回缺少 error 字段）")
        }
        val data = root["data"] ?: throw RepoException("后端没有返回数据")
        // 用 decodeFromString 而不是 decodeFromJsonElement：前者是 Json 的成员函数，
        // 不依赖扩展函数的 import 解析，跨版本最稳
        return json.decodeFromString<T>(data.toString())
    }

    suspend fun init(filesDir: String, defaultBaseUrl: String = DEFAULT_BASE): SettingsDto =
        parse(callRaw("init", buildJsonObject {
            put("filesDir", filesDir)
            put("defaultBaseUrl", defaultBaseUrl)
        }))

    suspend fun settings(): SettingsDto = parse(callRaw("settings.get"))

    suspend fun saveSettings(
        baseUrl: String,
        pageLimit: Int,
        proxyImages: Boolean,
        theme: String,
        debug: Boolean,
        preTranslate: Boolean,
    ): SettingsDto = parse(callRaw("settings.set", buildJsonObject {
        put("baseUrl", baseUrl)
        put("pageLimit", pageLimit)
        put("proxyImages", proxyImages)
        put("theme", theme)
        put("debug", debug)
        put("preTranslate", preTranslate)
    }))

    /** 手机里已经存了哪几页（不联网） */
    suspend fun episodeFiles(titleId: Long, no: Long): EpisodeFilesDto =
        parse(callRaw("episode.files", buildJsonObject {
            put("titleId", titleId)
            put("no", no)
        }))

    /**
     * 把这几个集交给后端下载（落点是**后端的本地库**，不是手机）。
     *
     * 一个任务能下多集：比每集单开省掉很多次「抓整份单集列表」。
     * keepLocal 由 Rust 侧带上（后端存储配了 WebDAV 时也要留本地副本，
     * 否则库里有这一集、一页都读不出来）。
     */
    suspend fun startDownload(titleId: Long, nos: List<Long>): DownloadJobDto =
        parse(callRaw("download.start", buildJsonObject {
            put("titleId", titleId)
            // 逗号串：Rust 侧的 nums_arg 两种写法都收
            put("nos", nos.joinToString(","))
        }))

    suspend fun downloadJob(id: String): DownloadJobDto =
        parse(callRaw("download.job", buildJsonObject { put("id", id) }))

    suspend fun cancelDownload(id: String): JsonElement =
        parse(callRaw("download.cancel", buildJsonObject { put("id", id) }))

    /** 本地库里这部作品已经入库了哪几集（只读后端磁盘） */
    suspend fun libraryCheck(titleId: Long): LibraryCheckDto =
        parse(callRaw("library.check", buildJsonObject { put("titleId", titleId) }))

    suspend fun debugLog(): DebugLogDto = parse(callRaw("debug.get"))

    suspend fun clearDebugLog(): DebugLogDto = parse(callRaw("debug.clear"))

    suspend fun health(): HealthDto = parse(callRaw("health"))

    /** 后端设置：面板那一页里 App 也管的几项（识图 / 预翻译 / 审校 / 翻译） */
    suspend fun backendSettings(): BackendSettingsDto = parse(callRaw("settings.remote.get"))

    /**
     * 提交后端设置。只发这份 DTO 里的键 ——
     * 后端 POST /api/settings 要整份 Settings，Rust 侧先读整份再按键覆盖，
     * App 没显示的字段（WebDAV、限速…）不会被清空。
     */
    suspend fun saveBackendSettings(next: BackendSettingsDto): BackendSettingsDto =
        parse(callRaw("settings.remote.set", buildJsonObject {
            put("patch", json.encodeToJsonElement(next))
        }))

    suspend fun board(tab: String = "ranking", page: Int = 1, limit: Int = 24): BoardDto =
        parse(callRaw("board", buildJsonObject {
            put("tab", tab)
            put("page", page)
            put("limit", limit)
        }))

    /**
     * 搜索。site = naver / kakao：两站的作品 ID 不通用
     * （Kakao 的 ID 在后端统一加了 1e9 偏移），不指明站就会搜错库。
     */
    suspend fun search(q: String, page: Int = 1, site: String = "naver"): SearchDto =
        parse(callRaw("search", buildJsonObject {
            put("q", q)
            put("page", page)
            put("site", site)
        }))

    suspend fun title(titleId: Long, page: Int = 1): TitleDto =
        parse(callRaw("title", buildJsonObject {
            put("titleId", titleId)
            put("page", page)
        }))

    suspend fun episode(titleId: Long, no: Long): PreviewDto =
        parse(callRaw("episode", buildJsonObject {
            put("titleId", titleId)
            put("no", no)
        }))

    suspend fun library(): LibraryDto = parse(callRaw("library"))

    suspend fun jobs(): List<JobDto> = parse(callRaw("jobs"))

    suspend fun glossary(titleId: Long): GlossaryDto =
        parse(callRaw("glossary", buildJsonObject { put("titleId", titleId) }))

    /** 本地库：某部作品的单集（只含有图片的） */
    suspend fun libraryEpisodes(dir: String): LibraryEpisodesDto =
        parse(callRaw("library.episodes", buildJsonObject { put("dir", dir) }))

    /** 本地库：某一集按顺序排好的图片地址 */
    suspend fun libraryEpisode(dir: String, no: Long): LocalEpisodeDto =
        parse(callRaw("library.episode", buildJsonObject {
            put("dir", dir)
            put("no", no)
        }))

    /** 文本翻译（标题 / 简介 / 集标题）：后端带术语表翻，App 只拿结果 */
    suspend fun translate(texts: List<String>, titleId: Long? = null): Map<String, String> =
        parse(callRaw("translate.texts", buildJsonObject {
            put("texts", kotlinx.serialization.json.JsonArray(texts.map { kotlinx.serialization.json.JsonPrimitive(it) }))
            if (titleId != null) put("titleId", titleId)
        }))

    /** 这一集每页的译文（读后端缓存；没译过的页 translated=false） */
    suspend fun episodeTranslation(titleId: Long, no: Long): EpisodeTranslationDto =
        parse(callRaw("translate.episode.get", buildJsonObject {
            put("titleId", titleId)
            put("no", no)
        }))

    /**
     * 把这些集交给后端排队补译。
     *
     * 后端是全局一条队列：同一时刻只跑一个任务，几部作品、几集都排着。
     * 一次带全集号，后端会把同作品的多次点击并成一条，不会排出重复任务。
     */
    suspend fun startTranslate(titleId: Long, nos: List<Long>): JsonElement =
        parse(callRaw("translate.start", buildJsonObject {
            put("titleId", titleId)
            put("nos", nos.joinToString(","))
        }))

    /** 让后端开始翻译这一集（已在跑就只是取进度）—— 前端只负责"点一下" */
    suspend fun startEpisodeTranslation(titleId: Long, no: Long): kotlinx.serialization.json.JsonElement =
        parse(callRaw("translate.episode.start", buildJsonObject {
            put("titleId", titleId)
            put("no", no)
        }))

    // ---------------------------------------------------------------- 翻译语料库

    /** 哪些作品已经 persist 了语料 */
    suspend fun corpusTitles(): CorpusTitlesDto =
        parse(callRaw("corpus.titles"))

    /** 一部的语料：术语 / 句对 / 审校（可筛集号与关键词） */
    suspend fun corpus(titleId: Long, no: Long? = null, q: String? = null, limit: Int = 0): CorpusDto =
        parse(callRaw("corpus.get", buildJsonObject {
            put("titleId", titleId)
            if (no != null && no > 0) put("no", no)
            if (!q.isNullOrBlank()) put("q", q)
            if (limit > 0) put("limit", limit)
        }))

    /** 整份语料库文档（Markdown 原文） */
    suspend fun corpusDoc(titleId: Long): CorpusDocDto =
        parse(callRaw("corpus.md", buildJsonObject { put("titleId", titleId) }))

    /** 自更新：查 GitHub 最新 release，和传入的当前版本比 */
    suspend fun checkUpdate(current: String): UpdateInfoDto =
        parse(callRaw("update.check", buildJsonObject { put("current", current) }))

    /** 自更新：把 APK 下到本地（路径由 Kotlin 传，Rust 只负责流式写文件） */
    suspend fun downloadUpdate(url: String, path: String): moe.rui.webtoon.data.DownloadResultDto =
        parse(callRaw("update.download", buildJsonObject {
            put("url", url)
            put("path", path)
        }))
}
