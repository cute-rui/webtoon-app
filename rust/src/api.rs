//! HTTP 层：唯一跟后端打交道的地方。
//!
//! 用 `ureq`（纯 rustls）而不是 reqwest/tokio：
//!   * 交叉编译到 Android 不需要 OpenSSL，也不用把 tokio 塞进 .so；
//!   * 调用点本来就在 Kotlin 的 IO 线程上，同步阻塞最简单；
//!   * 二进制能压在几 MB，冷启动更快。

use crate::debuglog;
use crate::model::*;
use crate::util::{absolutize, clamp_limit, clamp_page, encode_component, human_bytes};
use once_cell::sync::Lazy;
use serde_json::Value;
use std::path::{Path, PathBuf};
use std::time::Duration;
use ureq::Agent;

/// 全进程复用一个 Agent：连接池/keep-alive 都靠它
static AGENT: Lazy<Agent> = Lazy::new(|| {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(8))
        .timeout_read(Duration::from_secs(25))
        .user_agent(concat!(
            "webtoon-app/",
            env!("CARGO_PKG_VERSION"),
            " (android; rust-core)"
        ))
        .build()
});

fn build_url(base: &str, path: &str, query: &[(&str, String)]) -> String {
    let mut url = format!("{}{}", base.trim_end_matches('/'), path);
    if query.is_empty() {
        return url;
    }
    url.push('?');
    let mut first = true;
    for (k, v) in query {
        if !first {
            url.push('&');
        }
        first = false;
        url.push_str(&encode_component(k));
        url.push('=');
        url.push_str(&encode_component(v));
    }
    url
}

fn get_json(base: &str, path: &str, query: &[(&str, String)]) -> Result<Value, String> {
    let url = build_url(base, path, query);
    let t0 = std::time::Instant::now();
    let out = match AGENT.get(&url).call() {
        Ok(resp) => resp
            .into_json::<Value>()
            .map_err(|e| format!("后端返回的不是 JSON（{path}）：{e}")),
        Err(ureq::Error::Status(code, resp)) => {
            let body = resp.into_string().unwrap_or_default();
            Err(format!(
                "后端 HTTP {code}（{path}）：{}",
                truncate(body.trim(), 160)
            ))
        }
        Err(ureq::Error::Transport(t)) => Err(format!(
            "连不上后端：{t}。检查设置里的地址（现在填的是 {base}），以及手机和它是否同一网络"
        )),
    };
    let ms = t0.elapsed().as_millis();
    match &out {
        Ok(_) => debuglog::record("GET", ms, true, &url),
        Err(e) => debuglog::record("GET", ms, false, &format!("{e} ← {url}")),
    }
    out
}

fn truncate(s: &str, n: usize) -> String {
    if s.chars().count() <= n {
        return s.to_string();
    }
    s.chars().take(n).collect::<String>() + "…"
}

// ---------------------------------------------------------------- 业务方法

pub fn health(base: &str) -> Result<HealthDto, String> {
    let raw = get_json(base, "/api/health", &[])?;
    health_from_raw(&raw, base)
}

pub fn board(
    base: &str,
    proxy: bool,
    tab: &str,
    page: i64,
    limit: i64,
) -> Result<BoardDto, String> {
    let tab = match tab {
        "ranking" | "weekday" | "new" | "finished" | "genre" | "brand" | "daily" => tab.to_string(),
        other => return Err(format!("未知榜单：{other}")),
    };
    let page = clamp_page(page);
    let limit = clamp_limit(limit, 24);
    let raw = get_json(
        base,
        "/api/board",
        &[
            ("tab", tab.clone()),
            ("page", page.to_string()),
            ("limit", limit.to_string()),
        ],
    )?;
    board_from_raw(&raw, base, proxy, page, limit)
}

pub fn search(base: &str, proxy: bool, q: &str, page: i64) -> Result<SearchDto, String> {
    let page = clamp_page(page);
    let raw = get_json(
        base,
        "/api/search",
        &[("q", q.trim().to_string()), ("page", page.to_string())],
    )?;
    search_from_raw(&raw, base, proxy)
}

pub fn title(base: &str, proxy: bool, title_id: i64, page: i64) -> Result<TitleDto, String> {
    let page = clamp_page(page);
    let raw = get_json(
        base,
        &format!("/api/title/{title_id}"),
        &[("page", page.to_string())],
    )?;
    title_from_raw(&raw, base, proxy)
}

pub fn episode(base: &str, proxy: bool, title_id: i64, no: i64) -> Result<PreviewDto, String> {
    let raw = get_json(base, &format!("/api/episode/{title_id}/{no}"), &[])?;
    preview_from_raw(&raw, base, proxy)
}

pub fn library(base: &str, proxy: bool) -> Result<LibraryDto, String> {
    let raw = get_json(base, "/api/library", &[])?;
    library_from_raw(&raw, base, proxy)
}

pub fn jobs(base: &str) -> Result<Vec<JobDto>, String> {
    let raw = get_json(base, "/api/jobs", &[])?;
    jobs_from_raw(&raw)
}

pub fn glossary(base: &str, title_id: i64) -> Result<GlossaryDto, String> {
    let raw = get_json(base, "/api/glossary", &[("titleId", title_id.to_string())])?;
    glossary_from_raw(&raw)
}

fn post_json(base: &str, path: &str, body: &serde_json::Value) -> Result<Value, String> {
    let url = format!("{}{}", base.trim_end_matches('/'), path);
    let t0 = std::time::Instant::now();
    let out = match AGENT.post(&url).send_json(body.clone()) {
        Ok(resp) => resp
            .into_json::<Value>()
            .map_err(|e| format!("后端返回的不是 JSON（{path}）：{e}")),
        Err(ureq::Error::Status(code, resp)) => {
            let body = resp.into_string().unwrap_or_default();
            Err(format!(
                "后端 HTTP {code}（{path}）：{}",
                truncate(body.trim(), 160)
            ))
        }
        Err(ureq::Error::Transport(t)) => Err(format!("连不上后端：{t}")),
    };
    let ms = t0.elapsed().as_millis();
    match &out {
        Ok(_) => debuglog::record("POST", ms, true, &url),
        Err(e) => debuglog::record("POST", ms, false, &format!("{e} ← {url}")),
    }
    out
}

/// 取一集每页的译文（读后端缓存，不触发模型）
pub fn episode_translation(
    base: &str,
    title_id: i64,
    no: i64,
) -> Result<EpisodeTranslationDto, String> {
    let raw = get_json(
        base,
        "/api/translate/episode",
        &[("titleId", title_id.to_string()), ("no", no.to_string())],
    )?;
    serde_json::from_value(raw).map_err(|e| format!("译文解析失败：{e}"))
}

/// 文本翻译（标题/简介/集标题都走它，带 titleId 就能用上术语表）
pub fn translate_texts(
    base: &str,
    texts: &[String],
    title_id: Option<i64>,
) -> Result<std::collections::HashMap<String, String>, String> {
    if texts.is_empty() {
        return Ok(Default::default());
    }
    let mut body = serde_json::json!({ "texts": texts, "to": "zh-CN" });
    if let Some(id) = title_id {
        body["titleId"] = serde_json::json!(id);
    }
    let raw = post_json(base, "/api/translate", &body)?;
    let mut out = std::collections::HashMap::new();
    if let Some(items) = raw.get("items").and_then(|i| i.as_array()) {
        for it in items {
            let src = it.get("src").and_then(|v| v.as_str()).unwrap_or("");
            let dst = it.get("dst").and_then(|v| v.as_str()).unwrap_or("");
            if !src.is_empty() && !dst.trim().is_empty() {
                out.insert(src.to_string(), dst.to_string());
            }
        }
    }
    Ok(out)
}

/// 让后端开始翻译这一集（没开始才会真正干活；已在跑就直接返回进度）
pub fn start_episode_translation(base: &str, title_id: i64, no: i64) -> Result<Value, String> {
    post_json(
        base,
        "/api/translate/episode",
        &serde_json::json!({ "titleId": title_id, "no": no }),
    )
}

/// 把这些集交给后端排队补译（后端全局一次只跑一个任务，多部作品也排着）。
///
/// 一次请求带全集号：后端把同作品的多次点击并成一条任务，
/// 比分集逐个 POST 少一堆往返，也不会排出几条重复任务。
pub fn start_translate(base: &str, title_id: i64, nos: &[i64]) -> Result<Value, String> {
    post_json(
        base,
        "/api/translate/title",
        &serde_json::json!({
            "titleId": title_id,
            "episodes": nos,
            "onlyMissing": true,
        }),
    )
}

/// 本地库某部作品的单集列表（只保留有图片的集）
pub fn library_episodes(base: &str, dir: &str) -> Result<LibraryEpisodesDto, String> {
    let raw = get_json(base, "/api/library/episodes", &[("dir", dir.to_string())])?;
    let items = raw
        .get("episodes")
        .and_then(|e| e.as_array())
        .cloned()
        .unwrap_or_default();
    let mut episodes = Vec::new();
    for it in items {
        let name = it
            .get("name")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let images = it.get("images").and_then(|v| v.as_i64()).unwrap_or(0);
        if name.is_empty() || images <= 0 {
            continue;
        }
        let no = name
            .split('_')
            .next()
            .and_then(|s| s.trim_start_matches('0').parse::<i64>().ok())
            .unwrap_or(0);
        let pages = it.get("pages").and_then(|v| v.as_i64()).unwrap_or(0);
        let translated = it.get("translated").and_then(|v| v.as_i64()).unwrap_or(0);
        let title_id = it.get("titleId").and_then(|v| v.as_i64()).unwrap_or(0);
        episodes.push(LibraryEpisodeDto {
            name,
            title_id,
            no,
            images,
            pages,
            translated,
        });
    }
    Ok(LibraryEpisodesDto {
        dir: dir.to_string(),
        episodes,
    })
}

/// 本地库里某一集的图片地址（读后端磁盘，不联站点）
///
/// 后端给的是 `/files/…` 这种相对路径 —— 浏览器会自动补 origin，手机端不会。
/// 这里统一补成绝对地址，否则 Coil 拿到 "/files/x.jpg" 直接当无效地址丢掉，
/// 表现就是「本地库有集数、有译文，但一页图都出不来」。
pub fn library_episode(base: &str, dir: &str, no: i64) -> Result<LocalEpisodeDto, String> {
    let raw = get_json(
        base,
        "/api/library/episode",
        &[("dir", dir.to_string()), ("no", no.to_string())],
    )?;
    let mut dto: LocalEpisodeDto =
        serde_json::from_value(raw).map_err(|e| format!("本地单集解析失败：{e}"))?;
    dto.images = dto
        .images
        .iter()
        .map(|u| absolutize(base, u))
        .filter(|u| !u.is_empty())
        .collect();
    dto.count = dto.images.len() as i64;
    Ok(dto)
}

// ---------------------------------------------------------------- 后端下载（下进本地库）

/// 把这几集交给后端下载。
///
/// 下载的落点是**后端的本地库**（output/<titleId>_<标题>/episodes/...），
/// 不是手机：下完之后 /api/library 里就有这一部，阅读直接读磁盘原图，
/// 也不占手机空间。
///
/// keepLocal 是关键：后端存储如果配了 WebDAV，默认只上传不落本地，
/// 结果就是「库里有这一集、一页都读不出来」。
pub fn start_download(base: &str, title_id: i64, nos: &[i64]) -> Result<DownloadJobDto, String> {
    let body = serde_json::json!({
        "titleId": title_id,
        "episodes": nos,
        "mode": "range",
        "keepLocal": true,
    });
    let raw = post_json(base, "/api/download", &body)?;
    job_dto(raw)
}

/// 查一个下载任务的进度（按集给张数，UI 直接拿来刷胶囊）
pub fn download_job(base: &str, id: &str) -> Result<DownloadJobDto, String> {
    let raw = get_json(base, &format!("/api/jobs/{}", encode_component(id)), &[])?;
    job_dto(raw)
}

/// 取消下载任务（已下的图留在库里，不会删）
pub fn cancel_download(base: &str, id: &str) -> Result<Value, String> {
    post_json(
        base,
        &format!("/api/jobs/{}/cancel", encode_component(id)),
        &serde_json::json!({}),
    )
}

/// 本地库里这部作品已经入库了哪几集（每集几张图）。只读后端磁盘，不联网。
pub fn library_check(base: &str, title_id: i64) -> Result<LibraryCheckDto, String> {
    let raw = get_json(
        base,
        "/api/library/check",
        &[("titleId", title_id.to_string())],
    )?;
    serde_json::from_value(raw).map_err(|e| format!("本地库状态解析失败：{e}"))
}

fn job_dto(raw: Value) -> Result<DownloadJobDto, String> {
    let mut dto: DownloadJobDto =
        serde_json::from_value(raw).map_err(|e| format!("下载任务解析失败：{e}"))?;
    dto.bytes_human = human_bytes(dto.bytes.max(0) as u64);
    Ok(dto)
}

// ---------------------------------------------------------------- 后端设置（面板那一套）

/// 读后端设置原文。字段比 App 关心的多（WebDAV、限速、worker 数…），回写时要整份
pub fn backend_settings_raw(base: &str) -> Result<Value, String> {
    get_json(base, "/api/settings", &[])
}

/// App 关心的那几项（识图 / 预翻译 / 审校 / 翻译）
pub fn backend_settings(base: &str) -> Result<BackendSettingsDto, String> {
    let raw = backend_settings_raw(base)?;
    serde_json::from_value(raw).map_err(|e| format!("后端设置解析失败：{e}"))
}

/// 只把 patch 里出现的键盖回后端设置。
///
/// 后端 POST /api/settings 收的是整份 Settings（少一个 outputDir 就 400），
/// 所以必须先读、再按键覆盖、再整份写回。App 没显示的字段一个都不动。
pub fn backend_settings_patch(base: &str, patch: &Value) -> Result<BackendSettingsDto, String> {
    let mut cur = backend_settings_raw(base)?;
    let Some(obj) = cur.as_object_mut() else {
        return Err("后端设置不是 JSON 对象".to_string());
    };
    if let Some(p) = patch.as_object() {
        for (k, v) in p {
            obj.insert(k.clone(), v.clone());
        }
    }
    let saved = post_json(base, "/api/settings", &cur)?;
    serde_json::from_value(saved).map_err(|e| format!("后端返回的设置解析失败：{e}"))
}

// ---------------------------------------------------------------- 离线下载这一集

fn episode_dir(files_dir: &str, title_id: i64, no: i64) -> PathBuf {
    Path::new(files_dir)
        .join("episodes")
        .join(title_id.to_string())
        .join(format!("{no:04}"))
}

fn is_image(path: &Path) -> bool {
    matches!(
        path.extension()
            .and_then(|e| e.to_str())
            .unwrap_or("")
            .to_ascii_lowercase()
            .as_str(),
        "jpg" | "jpeg" | "png" | "webp"
    )
}

fn scan_images(dir: &Path) -> Vec<PathBuf> {
    let mut out: Vec<PathBuf> = std::fs::read_dir(dir)
        .map(|rd| {
            rd.flatten()
                .map(|e| e.path())
                .filter(|p| p.is_file() && is_image(p))
                .collect()
        })
        .unwrap_or_default();
    out.sort();
    out
}

fn files_dto(files_dir: &str, title_id: i64, no: i64) -> EpisodeFilesDto {
    let dir = episode_dir(files_dir, title_id, no);
    let files = scan_images(&dir);
    let bytes = files
        .iter()
        .filter_map(|p| std::fs::metadata(p).ok())
        .map(|m| m.len())
        .sum();
    EpisodeFilesDto {
        count: files.len() as i64,
        dir: dir.to_string_lossy().to_string(),
        files: files
            .iter()
            .map(|p| p.to_string_lossy().to_string())
            .collect(),
        bytes,
    }
}

/// 这一集已经存在手机里的图片（按页序号排好），没有就返回空列表。
///
/// 只读磁盘：老版本用「存到手机」下过的那几集，阅读时仍然走本地文件。
pub fn episode_files(files_dir: &str, title_id: i64, no: i64) -> Result<EpisodeFilesDto, String> {
    Ok(files_dto(files_dir, title_id, no))
}

/// 版本号比较：`1.10.0` > `1.9.9`，忽略前导 v；非数字段按 0 处理
pub fn version_newer(latest: &str, current: &str) -> bool {
    fn parse(v: &str) -> Vec<u64> {
        v.trim()
            .trim_start_matches('v')
            .split(['.', '-', '+'])
            .map(|p| p.parse::<u64>().unwrap_or(0))
            .collect()
    }
    let (mut a, mut b) = (parse(latest), parse(current));
    let n = a.len().max(b.len());
    a.resize(n, 0);
    b.resize(n, 0);
    a > b
}

/// 查 GitHub 最新 release（公开仓库，匿名即可，限流 60 次/小时）
pub fn latest_release(base: &str, repo: &str) -> Result<Value, String> {
    let url = format!(
        "{}/repos/{repo}/releases/latest",
        base.trim_end_matches('/')
    );
    match AGENT
        .get(&url)
        .set("Accept", "application/vnd.github+json")
        .call()
    {
        Ok(resp) => resp
            .into_json::<Value>()
            .map_err(|e| format!("GitHub 返回的不是 JSON：{e}")),
        Err(ureq::Error::Status(code, resp)) => {
            let body = resp.into_string().unwrap_or_default();
            let hint = match code {
                403 | 429 => "（本机 IP 触发了 GitHub 匿名限流，稍后再试）",
                404 => "（仓库不存在或还没发布过 release）",
                _ => "",
            };
            Err(format!(
                "GitHub HTTP {code}{hint}：{}",
                truncate(body.trim(), 160)
            ))
        }
        Err(ureq::Error::Transport(t)) => Err(format!("连不上 GitHub：{t}")),
    }
}

/// 把 GitHub release JSON 归一成客户端要的 DTO
pub fn update_info_from_raw(raw: &Value, current: &str) -> UpdateInfoDto {
    let s = |k: &str| {
        raw.get(k)
            .and_then(Value::as_str)
            .unwrap_or_default()
            .to_string()
    };
    let latest = s("tag_name").trim_start_matches('v').to_string();

    // 优先 webtoon-app-*.apk，其次任意第一个 .apk（.sha256 那种不算）
    let assets: Vec<&Value> = raw
        .get("assets")
        .and_then(Value::as_array)
        .map(|a| a.iter().collect())
        .unwrap_or_default();
    let is_apk = |a: &&&Value| {
        a.get("name")
            .and_then(Value::as_str)
            .map(|n| n.ends_with(".apk"))
            .unwrap_or(false)
    };
    let pick = assets
        .iter()
        .find(|a| {
            a.get("name")
                .and_then(Value::as_str)
                .map(|n| n.starts_with("webtoon-app-") && n.ends_with(".apk"))
                .unwrap_or(false)
        })
        .or_else(|| assets.iter().find(|a| is_apk(a)));

    let (apk_url, apk_size) = match pick {
        Some(a) => (
            a.get("browser_download_url")
                .and_then(Value::as_str)
                .unwrap_or_default()
                .to_string(),
            a.get("size").and_then(Value::as_i64).unwrap_or(0),
        ),
        None => (String::new(), 0),
    };

    // 草稿 / 预发布不出更新提示
    let draft = raw.get("draft").and_then(Value::as_bool).unwrap_or(false);
    let prerelease = raw
        .get("prerelease")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let has_update = !draft
        && !prerelease
        && !latest.is_empty()
        && !apk_url.is_empty()
        && version_newer(&latest, current);

    UpdateInfoDto {
        current: current.to_string(),
        latest,
        has_update,
        apk_url,
        apk_size,
        notes: s("body"),
        published_at: s("published_at"),
        html_url: s("html_url"),
    }
}

/// 下载专用 Agent：APK 十几 MB，弱网下一个 chunk 慢过 25 秒很常见，
/// 读超时放宽到 120 秒；连不上的情况靠下面的重试兜住。
static DL_AGENT: Lazy<Agent> = Lazy::new(|| {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(15))
        .timeout_read(Duration::from_secs(120))
        .redirects(8)
        .user_agent(concat!(
            "webtoon-app/",
            env!("CARGO_PKG_VERSION"),
            " (android; rust-core)"
        ))
        .build()
});

/// 把 APK 下到本地路径（GitHub release 会 302 到 objects.githubusercontent.com，ureq 自动跟）。
///
/// 先写 `<path>.part`，完整下完再改名：中途断流不会留下一个半截包。
/// 失败自动重试 3 次（每次重头下，不做断点续传 —— 文件不大，简单更可靠）。
pub fn download_to(url: &str, path: &str) -> Result<i64, String> {
    let part = format!("{path}.part");
    let mut last = String::new();
    for attempt in 1..=3u32 {
        match download_once(url, &part) {
            Ok(n) if n > 0 => {
                std::fs::rename(&part, path).map_err(|e| format!("保存安装包失败：{e}"))?;
                return Ok(n);
            }
            Ok(_) => last = "下载到 0 字节（网络被中途切断）".to_string(),
            Err(e) => last = e,
        }
        let _ = std::fs::remove_file(&part);
        if attempt < 3 {
            std::thread::sleep(Duration::from_millis(700 * attempt as u64));
        }
    }
    Err(format!("下载失败（已重试 3 次）：{last}"))
}

fn download_once(url: &str, part: &str) -> Result<i64, String> {
    let resp = DL_AGENT.get(url).call().map_err(|e| format!("{e}"))?;
    let mut f = std::fs::File::create(part).map_err(|e| format!("写文件失败：{e}"))?;
    let mut reader = resp.into_reader();
    std::io::copy(&mut reader, &mut f)
        .map(|n| n as i64)
        .map_err(|e| format!("下载中断：{e}"))
}

/// 纯文本 GET：语料库的 markdown 文档不是 JSON
fn get_text(base: &str, path: &str, query: &[(&str, String)]) -> Result<String, String> {
    let url = build_url(base, path, query);
    match AGENT.get(&url).call() {
        Ok(resp) => resp
            .into_string()
            .map_err(|e| format!("读响应失败（{path}）：{e}")),
        Err(ureq::Error::Status(code, resp)) => {
            let body = resp.into_string().unwrap_or_default();
            Err(format!(
                "后端 HTTP {code}（{path}）：{}",
                truncate(body.trim(), 160)
            ))
        }
        Err(ureq::Error::Transport(t)) => Err(format!(
            "连不上后端：{t}。检查设置里的地址（现在填的是 {base}），以及手机和它是否同一网络"
        )),
    }
}

// ---------------------------------------------------------------- 翻译语料库

/// 哪些作品已经 persist 了语料（不传 titleId 也能先列一份）
pub fn corpus_titles(base: &str) -> Result<CorpusTitlesDto, String> {
    let raw = get_json(base, "/api/corpus/titles", &[])?;
    serde_json::from_value(raw).map_err(|e| format!("语料库列表解析失败：{e}"))
}

/// 一部的语料：术语 / 句对 / 审校。文档另取（请求里固定带 md=0），省流量
pub fn corpus(
    base: &str,
    title_id: i64,
    no: Option<i64>,
    q: Option<&str>,
    limit: Option<i64>,
) -> Result<CorpusDto, String> {
    let mut query: Vec<(&str, String)> = vec![("titleId", title_id.to_string())];
    if let Some(no) = no.filter(|n| *n > 0) {
        query.push(("no", no.to_string()));
    }
    if let Some(kw) = q.map(str::trim).filter(|s| !s.is_empty()) {
        query.push(("q", kw.to_string()));
    }
    let lim = limit.unwrap_or(0);
    let lim = if lim <= 0 { 4000 } else { lim.min(20_000) };
    query.push(("limit", lim.to_string()));
    query.push(("md", "0".to_string()));
    let raw = get_json(base, "/api/corpus", &query)?;
    serde_json::from_value(raw).map_err(|e| format!("语料库解析失败：{e}"))
}

/// 整份语料库文档（Markdown 原文，App 的「文档」页直接显示/复制）
pub fn corpus_md(base: &str, title_id: i64, limit: Option<i64>) -> Result<CorpusDocDto, String> {
    let lim = limit.unwrap_or(0);
    let lim = if lim <= 0 { 100_000 } else { lim.min(500_000) };
    let text = get_text(
        base,
        "/api/corpus/md",
        &[
            ("titleId", title_id.to_string()),
            ("limit", lim.to_string()),
        ],
    )?;
    Ok(CorpusDocDto { markdown: text })
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 后端 /api/jobs/:id 的原样字段（camelCase，带每集进度）
    #[test]
    fn parses_download_job() {
        let raw = serde_json::json!({
            "id": "835753-20261206120000-42",
            "titleId": 835753,
            "titleName": "결혼은 당신 형과",
            "status": "running",
            "mode": "range",
            "progress": 37.5,
            "imagesTotal": 126,
            "imagesDone": 47,
            "imagesFailed": 1,
            "bytes": 1048576,
            "episodesTotal": 1,
            "episodesDone": 0,
            "episodesFailed": 0,
            "episodesSkipped": 0,
            "outputDir": "output/835753_결혼은 당신 형과",
            "storage": "local",
            "createdAt": "2026-12-06T12:00:00+08:00",
            "finishedAt": serde_json::Value::Null,
            "episodes": [
                { "no": 2, "subtitle": "2화", "status": "downloading",
                  "imagesTotal": 126, "imagesDone": 47, "bytes": 1048576, "error": null }
            ],
            "log": ["存储：本地磁盘"]
        });
        let dto = job_dto(raw).expect("parse");
        assert_eq!(dto.title_id, 835753);
        assert_eq!(dto.status, "running");
        assert_eq!(dto.images_total, 126);
        assert_eq!(dto.episodes[0].no, 2);
        assert_eq!(dto.episodes[0].images_done, 47);
        assert_eq!(dto.bytes_human, "1.0 MB");
        assert!(dto.finished_at.is_none());
    }

    /// 库里一部都没下过时后端回 dir=null、episodes=[]
    /// 排队中的一集：status=queued + 队列位次要能过 DTO（App 的胶囊显示「排队 2/5」靠它）
    #[test]
    fn parses_queued_translation() {
        let raw = serde_json::json!({
            "titleId": 849862,
            "no": 6,
            "status": "queued",
            "pagesTotal": 103,
            "pagesTranslated": 0,
            "pagesSettled": 0,
            "windowSize": 24,
            "windows": [[0, 1, 2]],
            "queuePosition": 2,
            "queueLength": 5,
            "pages": []
        });
        let dto: EpisodeTranslationDto = serde_json::from_value(raw).expect("parse");
        assert_eq!(dto.status, "queued");
        assert_eq!(dto.queue_position, 2);
        assert_eq!(dto.queue_length, 5);
        assert_eq!(dto.pages_settled, 0);
    }

    #[test]
    fn parses_empty_library_check() {
        let raw =
            serde_json::json!({ "titleId": 42, "dir": serde_json::Value::Null, "episodes": [] });
        let dto: LibraryCheckDto = serde_json::from_value(raw).expect("parse");
        assert_eq!(dto.title_id, 42);
        assert!(dto.dir.is_none());
        assert!(dto.episodes.is_empty());
    }

    /// 已入库：每集带张数，多给的字段（dir）要忽略掉而不是报错
    #[test]
    fn parses_library_check_with_episodes() {
        let raw = serde_json::json!({
            "titleId": 835753,
            "dir": "output/835753_결혼은 당신 형과",
            "episodes": [
                { "no": 1, "images": 127, "bytes": 27013342, "dir": "output/x/episodes/0001_1화" },
                { "no": 9, "images": 96, "bytes": 18300000 }
            ]
        });
        let dto: LibraryCheckDto = serde_json::from_value(raw).expect("parse");
        assert_eq!(dto.dir.as_deref(), Some("output/835753_결혼은 당신 형과"));
        assert_eq!(dto.episodes.len(), 2);
        assert_eq!(dto.episodes[0].images, 127);
        assert_eq!(dto.episodes[1].no, 9);
    }

    /// 离线目录只认图片，且按文件名排序（页序号即文件名）
    #[test]
    fn offline_dir_keeps_sorted_images_only() {
        let mut dir = std::env::temp_dir();
        dir.push(format!("webtoon-offline-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let files_dir = dir.to_string_lossy().to_string();
        let ep = episode_dir(&files_dir, 42, 3);
        std::fs::create_dir_all(&ep).unwrap();
        std::fs::write(ep.join("0002.jpg"), b"bb").unwrap();
        std::fs::write(ep.join("0001.png"), b"a").unwrap();
        std::fs::write(ep.join("notes.txt"), b"x").unwrap();
        let dto = files_dto(&files_dir, 42, 3);
        assert_eq!(dto.count, 2);
        assert_eq!(dto.bytes, 3);
        assert!(dto.files[0].ends_with("0001.png"));
        assert!(dto.dir.contains("42"));
        // total 是「这一集一共多少张」，只有下载时才填；离线扫盘给 0
        // 没下载过的集就是 0 张，不报错
        assert_eq!(files_dto(&files_dir, 42, 99).count, 0);
        let _ = std::fs::remove_dir_all(&dir);
    }

    /// 语料库接口的字段契约：后端加字段不该影响解析，必需字段要能落到 DTO 上
    #[test]
    fn parses_corpus_payload() {
        let raw = serde_json::json!({
            "titleId": 857023,
            "titleName": "857023_x",
            "dir": "output/857023_x",
            "updated": "2026-12-05T10:00:00+08:00",
            "rev": "abc123",
            "terms": [{"ko": "진들", "zh": "真德", "note": "人名", "pin": true, "aliases": []}],
            "recent": [["태초에", "太初之时"]],
            "sentences": [{"ko": "태초에", "zh": "太初之时", "no": 1, "page": 2, "source": "review", "changed": true}],
            "episodes": [{"no": 1, "subtitle": "", "pages": 11, "translatedPages": 11, "sentences": 36}],
            "reviews": [{
                "no": 1, "page": 3, "ok": true, "changed": 1, "notes": "改了一处称谓",
                "issues": [], "applied": [["진들", "真德"]],
                "rounds": 2, "tools": 1, "ms": 12832, "model": "auto/x"
            }],
            "totals": {"episodes": 1, "pages": 11, "translatedPages": 11, "sentences": 36, "pairs": 30, "terms": 1, "reviews": 1},
            "matched": 36,
            "markdown": "",
            "files": {"glossaryJson": 1966},
            "generatedAt": "2026-12-05T19:00:00+08:00"
        });
        let d: CorpusDto = serde_json::from_value(raw).expect("语料库 JSON 应该能解析");
        assert_eq!(d.title_id, 857023);
        assert_eq!(d.title_name, "857023_x");
        assert_eq!(d.terms.len(), 1);
        assert_eq!(d.terms[0].zh, "真德");
        assert!(d.terms[0].pin);
        assert_eq!(d.recent[0][1], "太初之时");
        assert_eq!(d.sentences[0].page, 2);
        assert!(d.sentences[0].changed);
        assert_eq!(d.reviews[0].applied[0][0], "진들");
        assert_eq!(d.reviews[0].ms, 12832);
        assert_eq!(d.totals.pairs, 30);
        assert_eq!(d.matched, 36);
    }

    #[test]
    fn urls_are_built_with_encoding() {
        let url = build_url(
            "http://h:8787/",
            "/api/search",
            &[("q", "참 교육".to_string()), ("page", "2".to_string())],
        );
        assert_eq!(
            url,
            "http://h:8787/api/search?q=%EC%B0%B8%20%EA%B5%90%EC%9C%A1&page=2"
        );
    }

    #[test]
    fn unknown_tab_is_rejected_before_any_network_call() {
        let err = board("http://127.0.0.1:1", true, "nope", 1, 24).unwrap_err();
        assert!(err.contains("未知榜单"), "{err}");
    }

    #[test]
    fn truncate_counts_chars_not_bytes() {
        assert_eq!(truncate("가나다라", 2), "가나…");
        assert_eq!(truncate("short", 10), "short");
    }

    #[test]
    fn version_compare_works() {
        assert!(version_newer("0.1.11", "0.1.10"));
        assert!(version_newer("v1.0.0", "0.99.99"));
        assert!(!version_newer("0.1.10", "0.1.10"));
        assert!(!version_newer("0.1.9", "0.1.10"));
        assert!(version_newer("1.2", "1.1.9"));
    }

    #[test]
    fn update_info_picks_apk_and_compares_version() {
        let raw = serde_json::json!({
            "tag_name": "v0.1.12",
            "body": "换行修复",
            "html_url": "https://github.com/cute-rui/webtoon-app/releases/tag/v0.1.12",
            "published_at": "2026-12-05T06:00:00Z",
            "draft": false,
            "prerelease": false,
            "assets": [
                {"name": "webtoon-app-0.1.12.apk.sha256", "size": 70, "browser_download_url": "https://x/s.sha256"},
                {"name": "webtoon-app-0.1.12.apk", "size": 12345, "browser_download_url": "https://x/a.apk"}
            ]
        });
        let d = update_info_from_raw(&raw, "0.1.11");
        assert_eq!(d.latest, "0.1.12");
        assert!(d.has_update);
        assert_eq!(d.apk_size, 12345);
        assert!(d.apk_url.ends_with("a.apk"));

        assert!(!update_info_from_raw(&raw, "0.1.12").has_update);

        let mut pre = raw.clone();
        pre["prerelease"] = serde_json::json!(true);
        assert!(!update_info_from_raw(&pre, "0.1.0").has_update);

        let mut noapk = raw.clone();
        noapk["assets"] = serde_json::json!([]);
        assert!(!update_info_from_raw(&noapk, "0.1.0").has_update);
        assert!(noapk["draft"].is_boolean());
    }
}
