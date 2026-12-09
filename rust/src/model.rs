//! 数据模型：把后端（`/api/*`）的原始 JSON 变成 App 直接能渲染的结构。
//!
//! 这里做三件在 Kotlin 里做会很啰嗦、而且容易两边不一致的事：
//!   1. 宽容解析：后端加字段/缺字段都不影响 App；
//!   2. 地址改写：Naver CDN 的图改成 `{base}/api/img?u=...`，手机只跟后端通信；
//!   3. 派生字段：体积人性化、访问状态中文、分页总数与上限。

use crate::util::{access_text, encode_component, human_bytes};
use serde::{Deserialize, Serialize};
use serde_json::Value;

// ---------------------------------------------------------------- 输出 DTO

#[derive(Debug, Clone, Default, Serialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct CardDto {
    pub title_id: i64,
    pub title_name: String,
    pub author: String,
    /// 已经过地址改写：真机上可以直接丢给 Coil 加载
    pub cover: String,
    pub star_score: f64,
    pub genre: String,
    pub finished: bool,
    pub adult: bool,
    #[serde(rename = "new")]
    pub is_new: bool,
    pub episodes: i64,
    pub rank: i64,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BoardDto {
    pub tab: String,
    pub page: i64,
    pub limit: i64,
    pub total: i64,
    pub total_pages: i64,
    pub items: Vec<CardDto>,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SearchDto {
    pub keyword: String,
    pub page: i64,
    pub total: i64,
    pub total_pages: i64,
    pub items: Vec<CardDto>,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct EpDto {
    pub no: i64,
    pub subtitle: String,
    pub charge: bool,
    pub star_score: f64,
    pub date: String,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TitleDto {
    pub title_id: i64,
    pub title_name: String,
    pub author: String,
    pub synopsis: String,
    pub genre: String,
    pub cover: String,
    pub finished: bool,
    pub adult: bool,
    pub daily_pass: bool,
    pub total_episodes: i64,
    pub page: i64,
    pub total_pages: i64,
    pub accessible: bool,
    pub note: Option<String>,
    pub episodes: Vec<EpDto>,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PreviewDto {
    pub title_id: i64,
    pub no: i64,
    /// 后端原始状态：ok / paid / login_required / age_restricted / daily_pass / not_found / error
    pub access: String,
    /// 上面那个状态的用户可读文案
    pub access_text: String,
    pub note: Option<String>,
    pub subtitle: String,
    /// 原图地址，已改写为走后端代理
    pub images: Vec<String>,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LibItemDto {
    pub title_id: i64,
    pub title_name: String,
    pub author: String,
    pub cover: String,
    pub genre: String,
    pub dir: String,
    pub episodes: i64,
    pub episodes_done: i64,
    pub images: i64,
    pub bytes: i64,
    pub bytes_human: String,
    pub updated_at: String,
    pub finished: bool,
    pub storage: String,
    /// 已知原图页数（后端读 cache/urls 算出，不联网）
    pub pages: i64,
    /// 其中已译的页数（同一页在 cache/ocr 里有缓存就算）
    pub translated: i64,
    /// 后端此刻是否正在给这部作品补译
    pub translating: bool,
    /// 补译任务的实时进度，没在跑时为空
    pub translate_detail: String,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LibraryDto {
    pub total_bytes: i64,
    pub total_human: String,
    pub storage: String,
    pub items: Vec<LibItemDto>,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct JobDto {
    pub id: String,
    pub title_id: i64,
    pub title_name: String,
    pub status: String,
    pub created_at: String,
    pub images_total: i64,
    pub images_done: i64,
    pub images_failed: i64,
    pub bytes: i64,
    pub bytes_human: String,
    pub episodes_total: i64,
    pub episodes_done: i64,
}

/// 一集在后端下载任务里的状态（进度按张数算，和面板一致）
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct DlEpDto {
    pub no: i64,
    pub subtitle: String,
    /// pending | fetching | downloading | done | skipped | failed
    pub status: String,
    pub images_total: i64,
    pub images_done: i64,
    pub bytes: i64,
    pub error: Option<String>,
}

/// 后端下载任务。
///
/// App 的「下载」不是把图拉到手机，而是让后端把这些集下进**后端的本地库**：
/// 下完之后 /api/library 里就有这一部，阅读直接读磁盘上的原图。
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct DownloadJobDto {
    pub id: String,
    pub title_id: i64,
    pub title_name: String,
    /// queued | running | done | failed | canceled | partial
    pub status: String,
    pub mode: String,
    pub progress: f64,
    pub images_total: i64,
    pub images_done: i64,
    pub images_failed: i64,
    pub bytes: i64,
    /// 人类可读体积（后端算好的，这里也补一份给 UI 直接用）
    pub bytes_human: String,
    pub episodes_total: i64,
    pub episodes_done: i64,
    pub episodes_failed: i64,
    pub episodes_skipped: i64,
    pub output_dir: String,
    /// local | webdav
    pub storage: String,
    pub created_at: String,
    pub finished_at: Option<String>,
    pub episodes: Vec<DlEpDto>,
}

/// 本地库里这部作品已入库的集（只扫后端磁盘，不联网）
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct LibraryCheckDto {
    pub title_id: i64,
    /// 本地库里这部作品的目录；None = 一部都还没下过
    pub dir: Option<String>,
    pub episodes: Vec<LibraryStateDto>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct LibraryStateDto {
    pub no: i64,
    pub images: i64,
    pub bytes: i64,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HealthDto {
    pub version: String,
    pub uptime_secs: i64,
    pub storage: String,
    pub base_url: String,
    pub remote_base: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TermDto {
    pub ko: String,
    pub zh: String,
    pub note: String,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GlossaryDto {
    pub title_id: i64,
    pub count: i64,
    pub rev: String,
    pub terms: Vec<TermDto>,
}

// ---------------------------------------------------------------- 原始结构

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct BoardRaw {
    tab: String,
    page: i64,
    limit: i64,
    total: i64,
    items: Vec<CardRaw>,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct CardRaw {
    title_id: i64,
    title_name: String,
    author: String,
    thumbnail_url: String,
    star_score: f64,
    genre: String,
    finish: bool,
    adult: bool,
    #[serde(rename = "new")]
    is_new: bool,
    total_episodes: i64,
    episodes: i64,
    rank: i64,
    synopsis: String,
    genres: Vec<String>,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct SearchRaw {
    keyword: String,
    page: i64,
    total: i64,
    total_pages: i64,
    items: Vec<CardRaw>,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct TitleRaw {
    meta: MetaRaw,
    page: i64,
    total_pages: i64,
    accessible: bool,
    note: Option<String>,
    episodes: Vec<EpRaw>,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct MetaRaw {
    title_id: i64,
    title_name: String,
    author: String,
    thumbnail_url: String,
    synopsis: String,
    genre: String,
    total_episodes: i64,
    finished: bool,
    daily_pass: bool,
    adult: bool,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct EpRaw {
    no: i64,
    subtitle: String,
    charge: bool,
    star_score: Option<f64>,
    service_date_description: String,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct PreviewRaw {
    title_id: i64,
    no: i64,
    access: String,
    note: Option<String>,
    subtitle: String,
    images: Vec<String>,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct LibraryRaw {
    total_bytes: u64,
    storage: String,
    items: Vec<LibRaw>,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct LibRaw {
    title_id: i64,
    title_name: String,
    author: String,
    thumbnail_url: String,
    genre: String,
    dir: String,
    episodes: i64,
    episodes_done: i64,
    images: u64,
    bytes: u64,
    updated_at: String,
    finished: bool,
    storage: String,
    pages: u64,
    translated: u64,
    translating: bool,
    translate_detail: String,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct JobRaw {
    id: String,
    title_id: i64,
    title_name: String,
    status: String,
    created_at: String,
    images_total: i64,
    images_done: i64,
    images_failed: i64,
    bytes: u64,
    episodes_total: i64,
    episodes_done: i64,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct HealthRaw {
    version: String,
    uptime_secs: i64,
    storage: String,
    remote_base: Option<String>,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct GlossaryRaw {
    title_id: i64,
    count: i64,
    rev: String,
    terms: Vec<TermRaw>,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct TermRaw {
    ko: String,
    zh: String,
    note: String,
}

// ---------------------------------------------------------------- 地址改写

/// 站内图床：Naver 的 pstatic / Kakao 的 kakaoentcdn、page-edge。
///
/// 只认这两家的域名，别的外链原样返回。手机连不上境外 CDN 的情况很常见，
/// 走 base + /api/img?u= 由后端代取是唯一稳的路 —— 后端那边两个站都已放行。
fn is_site_asset(url: &str) -> bool {
    let lower = url.to_ascii_lowercase();
    lower.contains("pstatic.net")
        || lower.contains("naver.com")
        || lower.contains("naver.net")
        || lower.contains("kakao.com")
        || lower.contains("kakaocdn.net")
        || lower.contains("kakaoentcdn.com")
        || lower.contains("kakaopage.com")
}

/// 封面/原图地址：走 `{base}/api/img?u=` 让后端代取。
/// 手机往往连不上 Naver CDN（地域/运营商），但一定连得上自己那台后端。
pub fn rewrite_image(base: &str, url: &str, proxy: bool) -> String {
    let url = url.trim();
    if url.is_empty() {
        return String::new();
    }
    // 后端库自己的相对地址（/files/… 的落盘长图、/api/stitch/… 的现拼长图）：
    // 拼上 base 才是可直接加载的绝对地址。不拼的话手机端拿到的是没有 host 的
    // 「/files/…」，图一律加载失败 —— 本地库阅读会变成一片遮罩。
    if url.starts_with('/') && !url.starts_with("//") {
        let b = base.trim_end_matches('/');
        if !b.is_empty() {
            return format!("{b}{url}");
        }
        return url.to_string();
    }
    if !proxy || !is_site_asset(url) {
        return url.to_string();
    }
    let base = base.trim_end_matches('/');
    if base.is_empty() {
        return url.to_string();
    }
    if url.starts_with(base) {
        return url.to_string(); // 已经是代理地址，别套两层
    }
    format!("{base}/api/img?u={}", encode_component(url))
}

fn card_from(raw: &CardRaw, base: &str, proxy: bool, rank_fallback: i64) -> CardDto {
    let episodes = if raw.total_episodes > 0 {
        raw.total_episodes
    } else {
        raw.episodes
    };
    let genre = if !raw.genre.trim().is_empty() {
        raw.genre.trim().to_string()
    } else {
        raw.genres
            .iter()
            .filter(|g| !g.trim().is_empty())
            .cloned()
            .collect::<Vec<_>>()
            .join(" / ")
    };
    CardDto {
        title_id: raw.title_id,
        title_name: raw.title_name.trim().to_string(),
        author: raw.author.trim().to_string(),
        cover: rewrite_image(base, &raw.thumbnail_url, proxy),
        star_score: if raw.star_score > 0.0 {
            raw.star_score
        } else {
            0.0
        },
        genre,
        finished: raw.finish,
        adult: raw.adult,
        is_new: raw.is_new,
        episodes,
        rank: if raw.rank > 0 {
            raw.rank
        } else {
            rank_fallback
        },
    }
}

// ---------------------------------------------------------------- 解析入口

pub fn board_from_raw(
    raw: &Value,
    base: &str,
    proxy: bool,
    page: i64,
    limit: i64,
) -> Result<BoardDto, String> {
    let r: BoardRaw =
        serde_json::from_value(raw.clone()).map_err(|e| format!("榜单解析失败：{e}"))?;
    let items: Vec<CardDto> = r
        .items
        .iter()
        .enumerate()
        .map(|(i, c)| card_from(c, base, proxy, (i + 1) as i64))
        .collect();
    let per_page = if r.limit > 0 { r.limit } else { limit };
    let total_pages = if r.total > 0 && per_page > 0 {
        (r.total + per_page - 1) / per_page
    } else {
        1
    };
    Ok(BoardDto {
        tab: if r.tab.is_empty() { "-".into() } else { r.tab },
        page: if r.page > 0 { r.page } else { page },
        limit: per_page,
        total: r.total,
        total_pages: total_pages.max(1),
        items,
    })
}

pub fn search_from_raw(raw: &Value, base: &str, proxy: bool) -> Result<SearchDto, String> {
    let r: SearchRaw =
        serde_json::from_value(raw.clone()).map_err(|e| format!("搜索解析失败：{e}"))?;
    let items: Vec<CardDto> = r
        .items
        .iter()
        .enumerate()
        .map(|(i, c)| card_from(c, base, proxy, (i + 1) as i64))
        .collect();
    Ok(SearchDto {
        keyword: r.keyword,
        page: r.page.max(1),
        total: r.total,
        total_pages: r.total_pages.max(1),
        items,
    })
}

pub fn title_from_raw(raw: &Value, base: &str, proxy: bool) -> Result<TitleDto, String> {
    let r: TitleRaw =
        serde_json::from_value(raw.clone()).map_err(|e| format!("作品详情解析失败：{e}"))?;
    let episodes = r
        .episodes
        .iter()
        .map(|e| EpDto {
            no: e.no,
            subtitle: e.subtitle.clone(),
            charge: e.charge,
            star_score: e.star_score.unwrap_or(0.0),
            date: e.service_date_description.clone(),
        })
        .collect();
    Ok(TitleDto {
        title_id: r.meta.title_id,
        title_name: r.meta.title_name.trim().to_string(),
        author: r.meta.author.trim().to_string(),
        synopsis: r.meta.synopsis.trim().to_string(),
        genre: r.meta.genre.clone(),
        cover: rewrite_image(base, &r.meta.thumbnail_url, proxy),
        finished: r.meta.finished,
        adult: r.meta.adult,
        daily_pass: r.meta.daily_pass,
        total_episodes: r.meta.total_episodes,
        page: r.page.max(1),
        total_pages: r.total_pages.max(1),
        accessible: r.accessible,
        note: r.note.filter(|s| !s.trim().is_empty()),
        episodes,
    })
}

pub fn preview_from_raw(raw: &Value, base: &str, proxy: bool) -> Result<PreviewDto, String> {
    let r: PreviewRaw =
        serde_json::from_value(raw.clone()).map_err(|e| format!("单集解析失败：{e}"))?;
    let access = if r.access.trim().is_empty() {
        "error".to_string()
    } else {
        r.access.trim().to_string()
    };
    let images = r
        .images
        .iter()
        .map(|u| rewrite_image(base, u, proxy))
        .filter(|u| !u.is_empty())
        .collect();
    Ok(PreviewDto {
        title_id: r.title_id,
        no: r.no,
        access_text: access_text(&access),
        access,
        note: r.note.filter(|s| !s.trim().is_empty()),
        subtitle: r.subtitle,
        images,
    })
}

pub fn library_from_raw(raw: &Value, base: &str, proxy: bool) -> Result<LibraryDto, String> {
    let r: LibraryRaw =
        serde_json::from_value(raw.clone()).map_err(|e| format!("本地库解析失败：{e}"))?;
    let items = r
        .items
        .iter()
        .map(|it| LibItemDto {
            title_id: it.title_id,
            title_name: it.title_name.clone(),
            author: it.author.clone(),
            cover: rewrite_image(base, &it.thumbnail_url, proxy),
            genre: it.genre.clone(),
            dir: it.dir.clone(),
            episodes: it.episodes,
            episodes_done: it.episodes_done,
            images: it.images as i64,
            bytes: it.bytes as i64,
            bytes_human: human_bytes(it.bytes),
            updated_at: it.updated_at.clone(),
            finished: it.finished,
            storage: if it.storage.is_empty() {
                "local".into()
            } else {
                it.storage.clone()
            },
            pages: it.pages as i64,
            translated: it.translated as i64,
            translating: it.translating,
            translate_detail: it.translate_detail.clone(),
        })
        .collect();
    Ok(LibraryDto {
        total_bytes: r.total_bytes as i64,
        total_human: human_bytes(r.total_bytes),
        storage: r.storage,
        items,
    })
}

pub fn jobs_from_raw(raw: &Value) -> Result<Vec<JobDto>, String> {
    // /api/jobs 正常给数组；空对象/空值当成"没有任务"，别让 UI 报错
    let r: Vec<JobRaw> = if raw.is_array() {
        serde_json::from_value(raw.clone()).map_err(|e| format!("任务解析失败：{e}"))?
    } else {
        Vec::new()
    };
    Ok(r.into_iter()
        .map(|j| JobDto {
            id: j.id,
            title_id: j.title_id,
            title_name: j.title_name,
            status: if j.status.is_empty() {
                "unknown".into()
            } else {
                j.status
            },
            created_at: j.created_at,
            images_total: j.images_total,
            images_done: j.images_done,
            images_failed: j.images_failed,
            bytes: j.bytes as i64,
            bytes_human: human_bytes(j.bytes),
            episodes_total: j.episodes_total,
            episodes_done: j.episodes_done,
        })
        .collect())
}

pub fn health_from_raw(raw: &Value, base: &str) -> Result<HealthDto, String> {
    let r: HealthRaw =
        serde_json::from_value(raw.clone()).map_err(|e| format!("健康检查解析失败：{e}"))?;
    Ok(HealthDto {
        version: r.version,
        uptime_secs: r.uptime_secs,
        storage: r.storage,
        base_url: base.to_string(),
        remote_base: r.remote_base.filter(|s| !s.trim().is_empty()),
    })
}

pub fn glossary_from_raw(raw: &Value) -> Result<GlossaryDto, String> {
    let r: GlossaryRaw =
        serde_json::from_value(raw.clone()).map_err(|e| format!("术语表解析失败：{e}"))?;
    Ok(GlossaryDto {
        title_id: r.title_id,
        count: if r.count > 0 {
            r.count
        } else {
            r.terms.len() as i64
        },
        rev: r.rev,
        terms: r
            .terms
            .into_iter()
            .filter(|t| !t.ko.trim().is_empty())
            .map(|t| TermDto {
                ko: t.ko,
                zh: t.zh,
                note: t.note,
            })
            .collect(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const BASE: &str = "http://192.168.0.100:8787";

    fn sample(name: &str) -> Value {
        let raw = match name {
            "board" => include_str!("../samples/board.json"),
            "search" => include_str!("../samples/search.json"),
            "title" => include_str!("../samples/title.json"),
            "episode" => include_str!("../samples/episode.json"),
            "library" => include_str!("../samples/library.json"),
            "jobs" => include_str!("../samples/jobs.json"),
            "glossary" => include_str!("../samples/glossary.json"),
            "health" => include_str!("../samples/health.json"),
            other => panic!("没有样张 {other}"),
        };
        serde_json::from_str(raw).expect("样张必须是合法 JSON")
    }

    #[test]
    fn board_becomes_cards_with_proxied_covers() {
        let b = board_from_raw(&sample("board"), BASE, true, 1, 24).unwrap();
        assert_eq!(b.tab, "ranking");
        assert!(b.items.len() >= 2);
        let first = &b.items[0];
        assert!(first.title_id > 0);
        assert!(!first.title_name.is_empty());
        assert!(
            first.cover.starts_with(&format!("{BASE}/api/img?u=")),
            "封面应改写成代理地址：{}",
            first.cover
        );
        assert!(first.cover.contains("pstatic.net"));
        assert!(b.total_pages >= 1);
    }

    #[test]
    fn proxy_switch_off_keeps_original_url() {
        let b = board_from_raw(&sample("board"), BASE, false, 1, 24).unwrap();
        assert!(b.items[0].cover.starts_with("https://"));
    }

    #[test]
    fn rewrite_image_edge_cases() {
        assert_eq!(rewrite_image(BASE, "", true), "");
        assert_eq!(
            rewrite_image(BASE, "https://example.com/a.jpg", true),
            "https://example.com/a.jpg"
        );
        let proxied = rewrite_image(BASE, "https://image-comic.pstatic.net/x.jpg", true);
        assert!(proxied.starts_with(&format!("{BASE}/api/img?u=https%3A%2F%2F")));
        // 已经是代理地址就不再套一层
        assert_eq!(rewrite_image(BASE, &proxied, true), proxied);
        // 后端库的相对地址要拼上 base，否则手机端拿不到 host
        assert_eq!(
            rewrite_image(BASE, "/files/a/001.jpg", true),
            format!("{BASE}/files/a/001.jpg")
        );
        assert_eq!(
            rewrite_image(BASE, "/api/stitch/1/2/3.jpg", false),
            format!("{BASE}/api/stitch/1/2/3.jpg")
        );
        // 协议相对地址（//host/x）不能当成后端相对路径
        assert_eq!(rewrite_image(BASE, "//host/x.jpg", true), "//host/x.jpg");
        // Kakao 的封面/正片也要走后端代理：手机直连 kakaoentcdn 基本不通
        let k = rewrite_image(
            BASE,
            "https://dn-img-page.kakao.com/download/resource?kid=abc/def",
            true,
        );
        assert!(k.starts_with(&format!("{BASE}/api/img?u=https%3A%2F%2Fdn-img-page")));
        let e = rewrite_image(
            BASE,
            "https://page-edge.kakao.com/sdownload/resource?kid=x",
            true,
        );
        assert!(e.starts_with(&format!("{BASE}/api/img?u=")));
    }

    #[test]
    fn search_items_join_genres() {
        let s = search_from_raw(&sample("search"), BASE, true).unwrap();
        assert!(!s.keyword.is_empty());
        let card = s.items.first().expect("搜索样张至少一条");
        assert!(card.title_id > 0);
        assert!(card.cover.starts_with(&format!("{BASE}/api/img?u=")));
    }

    #[test]
    fn title_exposes_episodes_and_meta() {
        let t = title_from_raw(&sample("title"), BASE, true).unwrap();
        assert!(t.title_id > 0);
        assert!(t.total_episodes >= t.episodes.len() as i64);
        assert!(t.cover.starts_with(&format!("{BASE}/api/img?u=")));
        assert!(!t.episodes.is_empty());
        assert!(t.episodes[0].no > 0);
    }

    #[test]
    fn preview_maps_access_state() {
        let p = preview_from_raw(&sample("episode"), BASE, true).unwrap();
        assert_eq!(p.access, "ok");
        assert_eq!(p.access_text, "可读");
        assert!(!p.images.is_empty());
        assert!(p
            .images
            .iter()
            .all(|u| u.starts_with(&format!("{BASE}/api/img?u="))));
    }

    #[test]
    fn library_sizes_are_humanized() {
        let l = library_from_raw(&sample("library"), BASE, true).unwrap();
        assert!(!l.items.is_empty());
        assert!(l.total_human.ends_with('B'));
        assert!(!l.items[0].bytes_human.is_empty());
        assert!(!l.items[0].cover.is_empty());
    }

    #[test]
    fn jobs_parse() {
        let j = jobs_from_raw(&sample("jobs")).unwrap();
        assert_eq!(j.len(), 1);
        assert_eq!(j[0].status, "running");
        assert!(j[0].bytes_human.ends_with('B'));
    }

    #[test]
    fn glossary_terms_parse() {
        let g = glossary_from_raw(&sample("glossary")).unwrap();
        assert_eq!(g.title_id, 857023);
        assert!(!g.terms.is_empty());
        assert!(!g.terms[0].ko.is_empty());
    }

    #[test]
    fn health_reports_base() {
        let h = health_from_raw(&sample("health"), BASE).unwrap();
        assert!(!h.version.is_empty());
        assert_eq!(h.base_url, BASE);
    }

    #[test]
    fn missing_fields_do_not_explode() {
        let empty = serde_json::json!({});
        assert!(board_from_raw(&empty, BASE, true, 1, 24).is_ok());
        assert!(title_from_raw(&empty, BASE, true).is_ok());
        assert!(library_from_raw(&empty, BASE, true).is_ok());
        assert!(jobs_from_raw(&empty).is_ok());
    }
}

// ---------------------------------------------------------------- 图内译注 / 审校

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OcrBlockDto {
    #[serde(default)]
    pub text: String,
    /// 视觉识图模式由模型直接给译文；tesseract 模式下为空
    #[serde(default)]
    pub cn: Option<String>,
    #[serde(default)]
    pub x: u32,
    #[serde(default)]
    pub y: u32,
    #[serde(default)]
    pub w: u32,
    #[serde(default)]
    pub h: u32,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OcrPageDto {
    #[serde(default)]
    pub width: u32,
    #[serde(default)]
    pub height: u32,
    #[serde(default)]
    pub blocks: Vec<OcrBlockDto>,
    #[serde(default)]
    pub cached: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OcrBatchItemDto {
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub result: Option<OcrPageDto>,
    #[serde(default)]
    pub error: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReviewBlock {
    #[serde(default)]
    pub ko: String,
    #[serde(default)]
    pub zh: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReviewPageIn {
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub blocks: Vec<ReviewBlock>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReviewIssueDto {
    #[serde(default)]
    pub page: i64,
    #[serde(default)]
    pub ko: String,
    #[serde(default)]
    pub old: String,
    #[serde(default)]
    pub new: String,
    #[serde(default)]
    pub why: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReviewPageOut {
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub blocks: Vec<ReviewBlock>,
    #[serde(default)]
    pub changed: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReviewOutDto {
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub pages: Vec<ReviewPageOut>,
    #[serde(default)]
    pub issues: Vec<ReviewIssueDto>,
    #[serde(default)]
    pub notes: String,
    #[serde(default)]
    pub applied: Vec<(String, String)>,
}

/// 一集里每页的译文（后端算好的，App 只负责画）
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EpisodePageDto {
    #[serde(default)]
    pub url: String,
    /// 有中文
    #[serde(default)]
    pub translated: bool,
    /// 有缓存（空页也算）
    #[serde(default)]
    pub processed: bool,
    /// 没活可干：已译，或确认是空白页
    #[serde(default)]
    pub settled: bool,
    #[serde(default)]
    pub page: Option<OcrPageDto>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EpisodeTranslationDto {
    #[serde(default)]
    pub title_id: i64,
    #[serde(default)]
    pub no: i64,
    /// idle | running | done
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub pages_total: i64,
    #[serde(default)]
    pub pages_translated: i64,
    /// 一窗多少张（后端给，默认 20）：前端按它把页面分组，整窗译完才撤遮罩
    #[serde(default)]
    pub window_size: i64,
    #[serde(default)]
    pub pages_processed: i64,
    /// 没活可干的页数（已译 + 确认空白）
    #[serde(default)]
    pub pages_settled: i64,
    /// 每一窗包含哪些页序号，第一窗从第一张待译页起
    #[serde(default)]
    pub windows: Vec<Vec<i64>>,
    /// 后台补译任务的细粒度进度。原样透传：后端给的就是 camelCase，
    /// 这里用 Value 而不是再抄一份结构，省得两边字段一改就对不上。
    #[serde(default)]
    pub progress: Option<serde_json::Value>,
    #[serde(default)]
    pub pages: Vec<EpisodePageDto>,
    /// 在补译全局队列里排第几（0 = 正在跑 / 已收工 / 没排队）
    #[serde(default)]
    pub queue_position: i64,
    /// 队列总长度
    #[serde(default)]
    pub queue_length: i64,
}

impl EpisodeTranslationDto {
    pub fn as_map(&self) -> std::collections::HashMap<String, OcrPageDto> {
        self.pages
            .iter()
            .filter(|p| p.translated)
            .filter_map(|p| p.page.clone().map(|page| (p.url.clone(), page)))
            .collect()
    }
}

// ---------------------------------------------------------------- 本地库阅读

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LibraryEpisodeDto {
    /// 目录名，例如 0001_1화. 이 결혼 안 하겠습니다
    #[serde(default)]
    pub name: String,
    /// 作品 ID（后端按目录名解析出来）；离线下载要拿它当目录名
    #[serde(default)]
    pub title_id: i64,
    /// 从目录名前 4 位解析出来的集号
    #[serde(default)]
    pub no: i64,
    #[serde(default)]
    pub images: i64,
    /// 这一集已知原图页数 / 已译页数（后端读缓存，不联网）
    #[serde(default)]
    pub pages: i64,
    #[serde(default)]
    pub translated: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LibraryEpisodesDto {
    #[serde(default)]
    pub dir: String,
    #[serde(default)]
    pub episodes: Vec<LibraryEpisodeDto>,
}

/// 手机本地的离线图片集合：files 按页序号排好，可直接喂给图片加载器
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EpisodeFilesDto {
    #[serde(default)]
    pub count: i64,
    #[serde(default)]
    pub dir: String,
    #[serde(default)]
    pub files: Vec<String>,
    #[serde(default)]
    pub bytes: u64,
}

/// 后端（面板）设置里 App 也要管的那几项。
///
/// 后端 POST /api/settings 要整份 Settings，少字段直接 400；所以 App 只发这里这几项，
/// 由 Rust 侧读出整份、按键覆盖后再写回。没列在这儿的字段（WebDAV、限速、worker 数…）
/// 属于面板的活，App 一个字节都不碰。
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct BackendSettingsDto {
    /// 图内识图总开关
    pub ocr: bool,
    /// 识图模型（magpie 上的 provider/model）
    pub ocr_vision_model: String,
    /// 一个窗口最多几张
    pub ocr_max_images: i64,
    /// 取图并发
    pub ocr_concurrency: i64,
    /// 预翻译：打开预览就让后端把整话译完
    pub pre_translate: bool,
    /// 每窗审校
    pub review: bool,
    pub review_model: String,
    /// none / low / medium / high / max
    pub review_effort: String,
    pub review_web: bool,
    pub review_glossary: bool,
    pub review_max_rounds: i64,
    /// 文本翻译开关
    pub translate: bool,
    /// auto / magpie / google
    pub translate_provider: String,
    pub translate_model: String,
    /// magpie 网关地址
    pub magpie_url: String,
}

impl Default for BackendSettingsDto {
    fn default() -> Self {
        Self {
            ocr: true,
            ocr_vision_model: String::new(),
            ocr_max_images: 24,
            ocr_concurrency: 6,
            pre_translate: true,
            review: true,
            review_model: String::new(),
            review_effort: "high".to_string(),
            review_web: true,
            review_glossary: true,
            review_max_rounds: 3,
            translate: true,
            translate_provider: "auto".to_string(),
            translate_model: String::new(),
            magpie_url: String::new(),
        }
    }
}

/// 调试日志的一条记录
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DebugEntryDto {
    /// epoch 毫秒，格式化交给 Kotlin
    pub at: u64,
    /// GET / POST / IMG / 方法名
    pub scope: String,
    pub ms: u64,
    pub ok: bool,
    pub text: String,
}

/// 调试日志整体：开关状态 + 最近的条目（最新在最前）
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DebugLogDto {
    pub enabled: bool,
    pub entries: Vec<DebugEntryDto>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalEpisodeDto {
    #[serde(default)]
    pub title_id: i64,
    #[serde(default)]
    pub no: i64,
    #[serde(default)]
    pub subtitle: String,
    /// 本地图片地址（/files/…，已百分号编码）
    #[serde(default)]
    pub images: Vec<String>,
    #[serde(default)]
    pub count: i64,
}

// ---------------------------------------------------------------- 自更新

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateInfoDto {
    /// 当前安装的版本
    #[serde(default)]
    pub current: String,
    /// 最新 release 的版本（tag 去掉 v）
    #[serde(default)]
    pub latest: String,
    #[serde(default)]
    pub has_update: bool,
    /// release 里那个 .apk 的下载地址
    #[serde(default)]
    pub apk_url: String,
    #[serde(default)]
    pub apk_size: i64,
    #[serde(default)]
    pub notes: String,
    #[serde(default)]
    pub published_at: String,
    #[serde(default)]
    pub html_url: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadResultDto {
    #[serde(default)]
    pub path: String,
    #[serde(default)]
    pub bytes: i64,
}

// ---------------------------------------------------------------- 翻译语料库

/// 术语条目（后端 glossary.json 里的那条）
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CorpusTermDto {
    #[serde(default)]
    pub ko: String,
    #[serde(default)]
    pub zh: String,
    #[serde(default)]
    pub note: String,
    #[serde(default)]
    pub pin: bool,
}

/// 页级韩中句对
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CorpusSentenceDto {
    #[serde(default)]
    pub ko: String,
    #[serde(default)]
    pub zh: String,
    #[serde(default)]
    pub no: i64,
    #[serde(default)]
    pub page: i64,
    /// review | vision | ocr
    #[serde(default)]
    pub source: String,
    #[serde(default)]
    pub changed: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CorpusEpisodeDto {
    #[serde(default)]
    pub no: i64,
    #[serde(default)]
    pub subtitle: String,
    #[serde(default)]
    pub pages: i64,
    #[serde(default)]
    pub translated_pages: i64,
    #[serde(default)]
    pub sentences: i64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CorpusIssueDto {
    #[serde(default)]
    pub ko: String,
    #[serde(default)]
    pub old: String,
    #[serde(default)]
    pub new: String,
    #[serde(default)]
    pub why: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CorpusReviewDto {
    #[serde(default)]
    pub no: i64,
    #[serde(default)]
    pub page: i64,
    #[serde(default)]
    pub ok: bool,
    #[serde(default)]
    pub changed: i64,
    #[serde(default)]
    pub notes: String,
    #[serde(default)]
    pub issues: Vec<CorpusIssueDto>,
    /// 写回术语表的条目：[[韩文, 中文], ...]
    #[serde(default)]
    pub applied: Vec<Vec<String>>,
    #[serde(default)]
    pub rounds: i64,
    #[serde(default)]
    pub tools: i64,
    #[serde(default)]
    pub ms: i64,
    #[serde(default)]
    pub model: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CorpusTotalsDto {
    #[serde(default)]
    pub episodes: i64,
    #[serde(default)]
    pub pages: i64,
    #[serde(default)]
    pub translated_pages: i64,
    #[serde(default)]
    pub sentences: i64,
    #[serde(default)]
    pub pairs: i64,
    #[serde(default)]
    pub terms: i64,
    #[serde(default)]
    pub reviews: i64,
}

/// 一部的完整语料：术语 + 句对 + 审校 +（可选）整份 markdown
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CorpusDto {
    #[serde(default)]
    pub title_id: i64,
    #[serde(default)]
    pub title_name: String,
    #[serde(default)]
    pub dir: String,
    #[serde(default)]
    pub updated: String,
    #[serde(default)]
    pub rev: String,
    #[serde(default)]
    pub terms: Vec<CorpusTermDto>,
    /// 最近译法：[[韩文, 中文], ...]
    #[serde(default)]
    pub recent: Vec<Vec<String>>,
    #[serde(default)]
    pub sentences: Vec<CorpusSentenceDto>,
    #[serde(default)]
    pub episodes: Vec<CorpusEpisodeDto>,
    #[serde(default)]
    pub reviews: Vec<CorpusReviewDto>,
    #[serde(default)]
    pub totals: CorpusTotalsDto,
    /// 命中（筛过之后的总数，可能大于 sentences.len()）
    #[serde(default)]
    pub matched: i64,
    /// 整份文档（App 的「文档」页单独取，这里一般空）
    #[serde(default)]
    pub markdown: String,
}

/// 语料库列表里的一行
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CorpusTitleDto {
    #[serde(default)]
    pub title_id: i64,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub sentences: i64,
    #[serde(default)]
    pub terms: i64,
    #[serde(default)]
    pub reviews: i64,
    #[serde(default)]
    pub pages: i64,
    #[serde(default)]
    pub translated_pages: i64,
    #[serde(default)]
    pub updated: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CorpusTitlesDto {
    #[serde(default)]
    pub root: String,
    #[serde(default)]
    pub items: Vec<CorpusTitleDto>,
}

/// 语料库文档（markdown 原文）
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CorpusDocDto {
    #[serde(default)]
    pub markdown: String,
}
