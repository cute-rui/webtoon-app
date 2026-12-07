package moe.rui.webtoon.data

import kotlinx.serialization.Serializable

/**
 * 这些 DTO 的字段名必须和 Rust 侧 `model.rs` 的 `#[serde(rename_all = "camelCase")]` 一致。
 * UI 只读这些结构，所有派生字段（封面代理地址、体积文案、访问状态文案）都是 Rust 算好的。
 */

@Serializable
data class SettingsDto(
    val baseUrl: String = "",
    val pageLimit: Int = 24,
    val proxyImages: Boolean = true,
    val theme: String = "system",
    /** 调试模式：记下每次请求的方法/地址/耗时/错误，设置页里直接看 */
    val debug: Boolean = false,
    /** 预翻译：打开阅读页就自动让后端把这集译完，不必先开「译注」。默认开 */
    val preTranslate: Boolean = true,
)

/**
 * 后端（面板）设置里 App 也管的那几项。
 *
 * 面板那一页有十几项（WebDAV、限速、worker 数…），App 只搬「看漫画时会调」的这些；
 * 回写时由 Rust 读出整份设置再覆盖这几个键，没显示的字段不会被清掉。
 */
@Serializable
data class BackendSettingsDto(
    /** 图内识图总开关 */
    val ocr: Boolean = true,
    /** 识图模型（magpie 上的 provider/model） */
    val ocrVisionModel: String = "",
    /** 识图思考强度：none / low / medium / high / max（只有 mistral-vibe/ 直连生效） */
    val ocrEffort: String = "none",
    /** 一个窗口最多几张 */
    val ocrMaxImages: Int = 24,
    /** 取图并发 */
    val ocrConcurrency: Int = 6,
    /** 预翻译：打开预览就让后端把整话译完 */
    val preTranslate: Boolean = true,
    /** 每窗审校 */
    val review: Boolean = true,
    val reviewModel: String = "",
    /** none / low / medium / high / max */
    val reviewEffort: String = "high",
    val reviewWeb: Boolean = true,
    val reviewGlossary: Boolean = true,
    val reviewMaxRounds: Int = 3,
    /** 文本翻译开关 */
    val translate: Boolean = true,
    /** auto / magpie / google */
    val translateProvider: String = "auto",
    val translateModel: String = "",
    /** magpie 网关地址 */
    val magpieUrl: String = "",
)

/** 手机本地的离线图片：files 按页序号排好，可直接喂给 Coil */
@Serializable
data class EpisodeFilesDto(
    val count: Int = 0,
    val dir: String = "",
    val files: List<String> = emptyList(),
    val bytes: Long = 0,
)

/** 一集在后端下载任务里的状态（进度按张数算，和面板一致） */
@Serializable
data class DlEpDto(
    val no: Long = 0,
    val subtitle: String = "",
    /** pending | fetching | downloading | done | skipped | failed */
    val status: String = "",
    val imagesTotal: Int = 0,
    val imagesDone: Int = 0,
    val bytes: Long = 0,
    val error: String? = null,
)

/**
 * 后端下载任务。
 *
 * App 的「下载」不是把图拉到手机，而是让后端把这些集下进**后端的本地库**：
 * 下完之后本地库列表里就有这一部，阅读直接读磁盘上的原图。
 */
@Serializable
data class DownloadJobDto(
    val id: String = "",
    val titleId: Long = 0,
    val titleName: String = "",
    /** queued | running | done | failed | canceled | partial */
    val status: String = "queued",
    val mode: String = "",
    val progress: Double = 0.0,
    val imagesTotal: Int = 0,
    val imagesDone: Int = 0,
    val imagesFailed: Int = 0,
    val bytes: Long = 0,
    val bytesHuman: String = "",
    val episodesTotal: Int = 0,
    val episodesDone: Int = 0,
    val episodesFailed: Int = 0,
    val episodesSkipped: Int = 0,
    val outputDir: String = "",
    val storage: String = "",
    val createdAt: String = "",
    val finishedAt: String? = null,
    val episodes: List<DlEpDto> = emptyList(),
) {
    /** 后端还在跑（queued 也算） */
    val running: Boolean get() = status == "queued" || status == "running"

    /** 收工了（成功或失败都算） */
    val finished: Boolean get() = !running
}

/** 本地库里已入库的一集 */
@Serializable
data class LibraryStateDto(
    val no: Long = 0,
    /** 这一集一共多少页 */
    val images: Int = 0,
    val bytes: Long = 0,
    /** 其中已经落在后端磁盘上的页数；小于 images 说明剩下的在网盘，读的时候才取 */
    val local: Int = 0,
)

/** 本地库里这部作品已入库的集（后端只扫磁盘，不联网） */
@Serializable
data class LibraryCheckDto(
    val titleId: Long = 0,
    /** 本地库里的目录；null = 一部都还没下过 */
    val dir: String? = null,
    val episodes: List<LibraryStateDto> = emptyList(),
)

/** 调试日志里的一条 */
@Serializable
data class DebugEntryDto(
    val at: Long = 0,
    val scope: String = "",
    val ms: Long = 0,
    val ok: Boolean = true,
    val text: String = "",
)

@Serializable
data class DebugLogDto(
    val enabled: Boolean = false,
    val entries: List<DebugEntryDto> = emptyList(),
)

@Serializable
data class HealthDto(
    val version: String = "",
    val uptimeSecs: Long = 0,
    val storage: String = "",
    val baseUrl: String = "",
    val remoteBase: String? = null,
)

@Serializable
data class CardDto(
    val titleId: Long = 0,
    val titleName: String = "",
    val author: String = "",
    val cover: String = "",
    val starScore: Double = 0.0,
    val genre: String = "",
    val finished: Boolean = false,
    val adult: Boolean = false,
    val new: Boolean = false,
    val episodes: Long = 0,
    val rank: Long = 0,
)

@Serializable
data class BoardDto(
    val tab: String = "",
    val page: Int = 1,
    val limit: Int = 24,
    val total: Long = 0,
    val totalPages: Int = 1,
    val items: List<CardDto> = emptyList(),
)

@Serializable
data class SearchDto(
    val keyword: String = "",
    val page: Int = 1,
    val total: Long = 0,
    val totalPages: Int = 1,
    val items: List<CardDto> = emptyList(),
)

@Serializable
data class EpisodeDto(
    val no: Long = 0,
    val subtitle: String = "",
    val charge: Boolean = false,
    val starScore: Double = 0.0,
    val date: String = "",
)

@Serializable
data class TitleDto(
    val titleId: Long = 0,
    val titleName: String = "",
    val author: String = "",
    val synopsis: String = "",
    val genre: String = "",
    val cover: String = "",
    val finished: Boolean = false,
    val adult: Boolean = false,
    val dailyPass: Boolean = false,
    val totalEpisodes: Long = 0,
    val page: Int = 1,
    val totalPages: Int = 1,
    val accessible: Boolean = false,
    val note: String? = null,
    val episodes: List<EpisodeDto> = emptyList(),
)

@Serializable
data class PreviewDto(
    val titleId: Long = 0,
    val no: Long = 0,
    val access: String = "",
    val accessText: String = "",
    val note: String? = null,
    val subtitle: String = "",
    val images: List<String> = emptyList(),
)

@Serializable
data class LibraryItemDto(
    val titleId: Long = 0,
    val titleName: String = "",
    val author: String = "",
    val cover: String = "",
    val genre: String = "",
    val dir: String = "",
    val episodes: Long = 0,
    val episodesDone: Long = 0,
    val images: Long = 0,
    val bytes: Long = 0,
    val bytesHuman: String = "",
    val updatedAt: String = "",
    val finished: Boolean = false,
    val storage: String = "local",
    /** 已知原图页数 / 已译页数（后端读缓存算的，不联网） */
    val pages: Long = 0,
    val translated: Long = 0,
    /** 后端此刻是否正在补译这部作品，以及实时进度 */
    val translating: Boolean = false,
    val translateDetail: String = "",
)

@Serializable
data class LibraryDto(
    val totalBytes: Long = 0,
    val totalHuman: String = "",
    val storage: String = "",
    val items: List<LibraryItemDto> = emptyList(),
)

@Serializable
data class JobDto(
    val id: String = "",
    val titleId: Long = 0,
    val titleName: String = "",
    val status: String = "",
    val createdAt: String = "",
    val imagesTotal: Long = 0,
    val imagesDone: Long = 0,
    val imagesFailed: Long = 0,
    val bytes: Long = 0,
    val bytesHuman: String = "",
    val episodesTotal: Long = 0,
    val episodesDone: Long = 0,
)

@Serializable
data class TermDto(
    val ko: String = "",
    val zh: String = "",
    val note: String = "",
)

@Serializable
data class GlossaryDto(
    val titleId: Long = 0,
    val count: Int = 0,
    val rev: String = "",
    val terms: List<TermDto> = emptyList(),
)

@Serializable
data class OcrBlockDto(
    val text: String = "",
    val cn: String? = null,
    val x: Int = 0,
    val y: Int = 0,
    val w: Int = 0,
    val h: Int = 0,
)

@Serializable
data class OcrPageDto(
    val width: Int = 0,
    val height: Int = 0,
    val blocks: List<OcrBlockDto> = emptyList(),
)

@Serializable
data class EpisodePageDto(
    val url: String = "",
    /// 有中文（阅读器能贴出字）
    val translated: Boolean = false,
    /// 有缓存（空页也算）
    val processed: Boolean = false,
    /// 没活可干：已译，或确认是空白页。遮罩按它撤，不看 processed
    val settled: Boolean = false,
    val page: OcrPageDto? = null,
)

/** 后端补译任务的细粒度进度：第几集第几窗、窗内识到第几张、是不是在审校、发了多少请求 */
@Serializable
data class TrProgressDto(
    val status: String = "",
    val pagesDone: Int = 0,
    val pagesTotal: Int = 0,
    val pagesSkipped: Int = 0,
    val currentEpisode: Long = 0,
    val message: String = "",
    /** prepare | ocr | review | gap | done | failed */
    val phase: String = "",
    val episodeIndex: Int = 0,
    val episodesTotal: Int = 0,
    val windowIndex: Int = 0,
    val windowTotal: Int = 0,
    val windowPagesDone: Int = 0,
    val windowPagesTotal: Int = 0,
    val windowRequestsSent: Int = 0,
    val windowRequestsPlanned: Int = 0,
    val requestsSent: Int = 0,
    val requestsPlanned: Int = 0,
    /** 后端拼好的一句话进度，直接显示 */
    val detail: String = "",
)

/** 一集的译文（后端算好的；App 只负责触发 + 轮询 + 画） */
@Serializable
data class EpisodeTranslationDto(
    val titleId: Long = 0,
    val no: Long = 0,
    /** idle | running | done */
    val status: String = "idle",
    val pagesTotal: Int = 0,
    val pagesTranslated: Int = 0,
    val pagesProcessed: Int = 0,
    /** 没活可干的页数（已译 + 确认空白） */
    val pagesSettled: Int = 0,
    val windowSize: Int = 20,
    /** 后端给的窗口计划：每窗是「页序号」列表，第一窗从第一张未译图起 20 张 */
    val windows: List<List<Int>> = emptyList(),
    /** 后台补译任务的细粒度进度（没有任务时为 null） */
    val progress: TrProgressDto? = null,
    /** 在全局补译队列里排第几（0 = 正在跑 / 已收工 / 没排队） */
    val queuePosition: Int = 0,
    /** 队列总长度 */
    val queueLength: Int = 0,
    val pages: List<EpisodePageDto> = emptyList(),
) {
    fun pageMap(): Map<String, OcrPageDto> = pages
        .filter { it.translated }
        .mapNotNull { p -> p.page?.let { p.url to it } }
        .toMap()
}

@Serializable
data class LibraryEpisodeDto(
    val name: String = "",
    /** 作品 ID：离线下载要拿它当本地目录名 */
    val titleId: Long = 0,
    val no: Long = 0,
    val images: Int = 0,
    /** 这一集已知原图页数 / 已译页数 */
    val pages: Long = 0,
    val translated: Long = 0,
)

@Serializable
data class LibraryEpisodesDto(
    val dir: String = "",
    val episodes: List<LibraryEpisodeDto> = emptyList(),
)

/** 本地库里的一集：图片地址由后端从磁盘给出 */
@Serializable
data class LocalEpisodeDto(
    val titleId: Long = 0,
    val no: Long = 0,
    val subtitle: String = "",
    val images: List<String> = emptyList(),
    val count: Int = 0,
)

/** 自更新：GitHub 最新 release 与当前安装版本对比的结果 */
@Serializable
data class UpdateInfoDto(
    val current: String = "",
    val latest: String = "",
    val hasUpdate: Boolean = false,
    val apkUrl: String = "",
    val apkSize: Long = 0,
    val notes: String = "",
    val publishedAt: String = "",
    val htmlUrl: String = "",
)

/** 下载结果：本地 APK 路径与字节数 */
@Serializable
data class DownloadResultDto(
    val path: String = "",
    val bytes: Long = 0,
)

// ---------------------------------------------------------------- 翻译语料库

@Serializable
data class CorpusTermDto(
    val ko: String = "",
    val zh: String = "",
    val note: String = "",
    val pin: Boolean = false,
)

@Serializable
data class CorpusSentenceDto(
    val ko: String = "",
    val zh: String = "",
    val no: Long = 0,
    val page: Int = 0,
    /** review | vision | ocr */
    val source: String = "",
    val changed: Boolean = false,
)

@Serializable
data class CorpusEpisodeDto(
    val no: Long = 0,
    val subtitle: String = "",
    val pages: Int = 0,
    val translatedPages: Int = 0,
    val sentences: Int = 0,
)

@Serializable
data class CorpusIssueDto(
    val ko: String = "",
    val old: String = "",
    val new: String = "",
    val why: String = "",
)

@Serializable
data class CorpusReviewDto(
    val no: Long = 0,
    val page: Int = 0,
    val ok: Boolean = false,
    val changed: Int = 0,
    val notes: String = "",
    val issues: List<CorpusIssueDto> = emptyList(),
    /** 写回术语表的条目：[[韩文, 中文], ...] */
    val applied: List<List<String>> = emptyList(),
    val rounds: Int = 0,
    val tools: Int = 0,
    val ms: Long = 0,
    val model: String = "",
)

@Serializable
data class CorpusTotalsDto(
    val episodes: Int = 0,
    val pages: Int = 0,
    val translatedPages: Int = 0,
    val sentences: Int = 0,
    val pairs: Int = 0,
    val terms: Int = 0,
    val reviews: Int = 0,
)

/** 一部的语料：术语 + 句对 + 审校（文档单独取） */
@Serializable
data class CorpusDto(
    val titleId: Long = 0,
    val titleName: String = "",
    val dir: String = "",
    val updated: String = "",
    val rev: String = "",
    val terms: List<CorpusTermDto> = emptyList(),
    /** 最近译法：[[韩文, 中文], ...] */
    val recent: List<List<String>> = emptyList(),
    val sentences: List<CorpusSentenceDto> = emptyList(),
    val episodes: List<CorpusEpisodeDto> = emptyList(),
    val reviews: List<CorpusReviewDto> = emptyList(),
    val totals: CorpusTotalsDto = CorpusTotalsDto(),
    /** 筛过之后的命中总数（可能大于 sentences.size） */
    val matched: Int = 0,
    val markdown: String = "",
)

@Serializable
data class CorpusTitleDto(
    val titleId: Long = 0,
    val name: String = "",
    val sentences: Int = 0,
    val terms: Int = 0,
    val reviews: Int = 0,
    val pages: Int = 0,
    val translatedPages: Int = 0,
    val updated: String = "",
)

@Serializable
data class CorpusTitlesDto(
    val root: String = "",
    val items: List<CorpusTitleDto> = emptyList(),
)

/** 整份语料库文档（Markdown 原文） */
@Serializable
data class CorpusDocDto(
    val markdown: String = "",
)
