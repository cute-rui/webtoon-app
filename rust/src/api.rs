//! HTTP 层：唯一跟后端打交道的地方。
//!
//! 用 `ureq`（纯 rustls）而不是 reqwest/tokio：
//!   * 交叉编译到 Android 不需要 OpenSSL，也不用把 tokio 塞进 .so；
//!   * 调用点本来就在 Kotlin 的 IO 线程上，同步阻塞最简单；
//!   * 二进制能压在几 MB，冷启动更快。

use crate::model::*;
use crate::util::{clamp_limit, clamp_page, encode_component};
use once_cell::sync::Lazy;
use serde_json::Value;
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
    match AGENT.get(&url).call() {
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
    }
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
    match AGENT.post(&url).send_json(body.clone()) {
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
    }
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
        episodes.push(LibraryEpisodeDto { name, no, images });
    }
    Ok(LibraryEpisodesDto {
        dir: dir.to_string(),
        episodes,
    })
}

/// 本地库里某一集的图片地址（读后端磁盘，不联站点）
pub fn library_episode(base: &str, dir: &str, no: i64) -> Result<LocalEpisodeDto, String> {
    let raw = get_json(
        base,
        "/api/library/episode",
        &[("dir", dir.to_string()), ("no", no.to_string())],
    )?;
    serde_json::from_value(raw).map_err(|e| format!("本地单集解析失败：{e}"))
}

#[cfg(test)]
mod tests {
    use super::*;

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
}
