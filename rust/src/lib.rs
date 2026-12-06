//! webtoon-core —— Android 客户端里"除了 UI 全在 Rust"的那一半。
//!
//! 边界很清楚：
//!   * Kotlin/Compose 只做渲染与交互（列表、卡片、图片、导航、输入框）。
//!   * 这里负责剩下的全部：HTTP 客户端、JSON 模型、后端地址与设置的持久化、
//!     图片地址改写（走统一的反向代理，避免手机端被 CDN 地域限制）、
//!     访问状态到中文文案的映射、分页与上限裁剪、错误归一化。
//!
//! 对外只有两个符号：
//!   * [`call`]：`call(method, args_json) -> envelope_json`，纯字符串进出，方便 JNI。
//!   * `Java_moe_rui_webtoon_core_RustBridge_nativeCall`（`jni_bridge.rs`，只在 Android 目标编译）。
//!
//! 所有导出都返回同一个信封，Kotlin 侧只需要一套解析：
//! ```json
//! {"ok": true,  "data": { ... }}
//! {"ok": false, "error": "一句话原因"}
//! ```

mod api;
mod debuglog;
mod jni_bridge;
mod model;
mod settings;
mod util;

use once_cell::sync::Lazy;
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::Mutex;

pub use model::*;
pub use settings::{Settings, SettingsDto};
pub use util::{encode_component, human_bytes};

/// 与 `Cargo.toml` 的版本一致，UI 的"关于"里显示用
pub const VERSION: &str = env!("CARGO_PKG_VERSION");

struct Ctx {
    files_dir: PathBuf,
    settings: Settings,
}

static CTX: Lazy<Mutex<Option<Ctx>>> = Lazy::new(|| Mutex::new(None));

/// 统一的入口：给 JNI 用，也给 `cargo test` 用。
pub fn call(method: &str, args: &str) -> String {
    let args: Value = if args.trim().is_empty() {
        json!({})
    } else {
        // 参数坏了不该炸：当成空对象，让各方法自己报"缺参数"
        serde_json::from_str(args).unwrap_or_else(|_| json!({}))
    };
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| dispatch(method, &args)));
    match result {
        Ok(Ok(data)) => json!({ "ok": true, "data": data }).to_string(),
        Ok(Err(msg)) => json!({ "ok": false, "error": msg }).to_string(),
        Err(_) => {
            json!({ "ok": false, "error": "Rust 核心内部 panic（已捕获，App 不会崩）" }).to_string()
        }
    }
}

fn dispatch(method: &str, args: &Value) -> Result<Value, String> {
    match method {
        "init" => init(args),
        "version" => Ok(json!({ "version": VERSION })),
        "settings.get" => Ok(to_value(&settings_dto()?)?),
        "settings.set" => settings_set(args),
        "health" => {
            let (base, _) = conn()?;
            Ok(to_value(&api::health(&base)?)?)
        }
        "board" => {
            let (base, proxy) = conn()?;
            let tab = str_arg(args, "tab").unwrap_or_else(|| "ranking".to_string());
            let page = int_arg(args, "page").unwrap_or(1);
            let limit = int_arg(args, "limit").unwrap_or(0);
            Ok(to_value(&api::board(&base, proxy, &tab, page, limit)?)?)
        }
        "search" => {
            let (base, proxy) = conn()?;
            let q = str_arg(args, "q").unwrap_or_default();
            if q.trim().is_empty() {
                return Err("搜索词为空".to_string());
            }
            let page = int_arg(args, "page").unwrap_or(1);
            Ok(to_value(&api::search(&base, proxy, &q, page)?)?)
        }
        "title" => {
            let (base, proxy) = conn()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            let page = int_arg(args, "page").unwrap_or(1);
            Ok(to_value(&api::title(&base, proxy, id, page)?)?)
        }
        "episode" => {
            let (base, proxy) = conn()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            let no = int_arg(args, "no").ok_or_else(|| "缺 no".to_string())?;
            Ok(to_value(&api::episode(&base, proxy, id, no)?)?)
        }
        "library" => {
            let (base, proxy) = conn()?;
            Ok(to_value(&api::library(&base, proxy)?)?)
        }
        "jobs" => {
            let (base, _) = conn()?;
            Ok(to_value(&api::jobs(&base)?)?)
        }
        "library.episodes" => {
            let (base, _) = conn()?;
            let dir = str_arg(args, "dir").ok_or_else(|| "缺 dir".to_string())?;
            Ok(to_value(&api::library_episodes(&base, &dir)?)?)
        }
        "library.episode" => {
            let (base, _) = conn()?;
            let dir = str_arg(args, "dir").ok_or_else(|| "缺 dir".to_string())?;
            let no = int_arg(args, "no").ok_or_else(|| "缺 no".to_string())?;
            Ok(to_value(&api::library_episode(&base, &dir, no)?)?)
        }
        "episode.files" => {
            let dir = files_dir()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            let no = int_arg(args, "no").ok_or_else(|| "缺 no".to_string())?;
            Ok(to_value(&api::episode_files(&dir, id, no)?)?)
        }
        "download.start" => {
            let (base, _) = conn()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            let nos = nums_arg(args, "nos");
            if nos.is_empty() {
                return Err("没有要下载的集".to_string());
            }
            Ok(to_value(&api::start_download(&base, id, &nos)?)?)
        }
        "download.job" => {
            let (base, _) = conn()?;
            let id = str_arg(args, "id").ok_or_else(|| "缺 id".to_string())?;
            Ok(to_value(&api::download_job(&base, &id)?)?)
        }
        "download.cancel" => {
            let (base, _) = conn()?;
            let id = str_arg(args, "id").ok_or_else(|| "缺 id".to_string())?;
            Ok(api::cancel_download(&base, &id)?)
        }
        "library.check" => {
            let (base, _) = conn()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            Ok(to_value(&api::library_check(&base, id)?)?)
        }
        "settings.remote.get" => {
            let (base, _) = conn()?;
            Ok(to_value(&api::backend_settings(&base)?)?)
        }
        "settings.remote.set" => {
            let (base, _) = conn()?;
            // 只发改过的键；Rust 侧读出整份再覆盖，后端要的是整份 Settings
            let patch = args.get("patch").cloned().unwrap_or_else(|| json!({}));
            Ok(to_value(&api::backend_settings_patch(&base, &patch)?)?)
        }
        "debug.get" => Ok(to_value(&debuglog::snapshot_dto())?),
        "debug.clear" => {
            debuglog::clear();
            Ok(to_value(&debuglog::snapshot_dto())?)
        }
        "corpus.titles" => {
            let (base, _) = conn()?;
            Ok(to_value(&api::corpus_titles(&base)?)?)
        }
        "corpus.get" => {
            let (base, _) = conn()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            let no = int_arg(args, "no");
            let q = str_arg(args, "q");
            let limit = int_arg(args, "limit");
            Ok(to_value(&api::corpus(&base, id, no, q.as_deref(), limit)?)?)
        }
        "corpus.md" => {
            let (base, _) = conn()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            let limit = int_arg(args, "limit");
            Ok(to_value(&api::corpus_md(&base, id, limit)?)?)
        }
        "translate.texts" => {
            let (base, _) = conn()?;
            let texts: Vec<String> = args
                .get("texts")
                .and_then(|t| t.as_array())
                .map(|a| {
                    a.iter()
                        .filter_map(|x| x.as_str().map(str::to_string))
                        .collect()
                })
                .unwrap_or_default();
            if texts.is_empty() {
                return Ok(json!({}));
            }
            let title_id = int_arg(args, "titleId");
            Ok(to_value(&api::translate_texts(&base, &texts, title_id)?)?)
        }
        "translate.episode.get" => {
            let (base, _) = conn()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            let no = int_arg(args, "no").ok_or_else(|| "缺 no".to_string())?;
            Ok(to_value(&api::episode_translation(&base, id, no)?)?)
        }
        "translate.start" => {
            let (base, _) = conn()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            let nos = nums_arg(args, "nos");
            if nos.is_empty() {
                return Err("没有要翻译的集".to_string());
            }
            Ok(api::start_translate(&base, id, &nos)?)
        }
        "translate.episode.start" => {
            let (base, _) = conn()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            let no = int_arg(args, "no").ok_or_else(|| "缺 no".to_string())?;
            Ok(api::start_episode_translation(&base, id, no)?)
        }
        "update.check" => {
            let repo = str_arg(args, "repo").unwrap_or_else(|| "cute-rui/webtoon-app".to_string());
            let current = str_arg(args, "current").unwrap_or_else(|| "0.0.0".to_string());
            let base =
                str_arg(args, "base").unwrap_or_else(|| "https://api.github.com".to_string());
            let raw = api::latest_release(&base, &repo)?;
            Ok(to_value(&api::update_info_from_raw(&raw, &current))?)
        }
        "update.download" => {
            let url = str_arg(args, "url").ok_or_else(|| "缺 url".to_string())?;
            let path = str_arg(args, "path").ok_or_else(|| "缺 path".to_string())?;
            if url.trim().is_empty() {
                return Err("下载地址为空".to_string());
            }
            let bytes = api::download_to(&url, &path)?;
            Ok(json!({ "path": path, "bytes": bytes }))
        }
        "glossary" => {
            let (base, _) = conn()?;
            let id = int_arg(args, "titleId").ok_or_else(|| "缺 titleId".to_string())?;
            Ok(to_value(&api::glossary(&base, id)?)?)
        }
        other => Err(format!("未知方法：{other}")),
    }
}

// ---------------------------------------------------------------- 上下文

fn init(args: &Value) -> Result<Value, String> {
    let files_dir = str_arg(args, "filesDir").unwrap_or_default();
    let default_base = str_arg(args, "defaultBaseUrl")
        .filter(|s| !s.trim().is_empty())
        .unwrap_or_else(|| settings::DEFAULT_BASE.to_string());
    let dir = PathBuf::from(files_dir.trim());
    if !dir.as_os_str().is_empty() {
        std::fs::create_dir_all(&dir).map_err(|e| format!("创建应用目录失败：{e}"))?;
    }
    let existed = Settings::path_in(&dir).exists();
    let mut s = Settings::load(&dir);
    if !existed || s.base_url.trim().is_empty() {
        s.base_url = default_base;
    }
    s.normalize();
    s.save(&dir)?;
    debuglog::set_enabled(s.debug);
    let dto = SettingsDto::from(&s);
    {
        let mut guard = CTX.lock().map_err(|_| "状态锁被污染".to_string())?;
        *guard = Some(Ctx {
            files_dir: dir,
            settings: s,
        });
    }
    // data 直接就是设置本身（Kotlin 的 SettingsDto 忽略未知字段），另附 version 给"关于"页
    let mut data = serde_json::to_value(&dto).map_err(|e| format!("序列化失败：{e}"))?;
    if let Value::Object(ref mut map) = data {
        map.insert("version".into(), json!(VERSION));
    }
    Ok(data)
}

fn with_ctx<T>(f: impl FnOnce(&Ctx) -> Result<T, String>) -> Result<T, String> {
    let guard = CTX.lock().map_err(|_| "状态锁被污染".to_string())?;
    match guard.as_ref() {
        Some(ctx) => f(ctx),
        None => Err("核心还没初始化（Kotlin 侧先调 init）".to_string()),
    }
}

fn with_ctx_mut<T>(f: impl FnOnce(&mut Ctx) -> Result<T, String>) -> Result<T, String> {
    let mut guard = CTX.lock().map_err(|_| "状态锁被污染".to_string())?;
    match guard.as_mut() {
        Some(ctx) => f(ctx),
        None => Err("核心还没初始化（Kotlin 侧先调 init）".to_string()),
    }
}

/// 一次取齐「后端地址 + 是否走图片代理」
fn conn() -> Result<(String, bool), String> {
    with_ctx(|ctx| {
        let base = ctx.settings.base_url.trim().to_string();
        if base.is_empty() {
            Err("还没设置后端地址（设置页填 http://<局域网 IP>:8787）".to_string())
        } else {
            Ok((base, ctx.settings.proxy_images))
        }
    })
}

/// 应用私有目录（图片缓存放这里；Android 上就是 filesDir）
fn files_dir() -> Result<String, String> {
    with_ctx(|ctx| {
        let d = ctx.files_dir.to_string_lossy().to_string();
        if d.trim().is_empty() {
            Err("应用目录不可用（Kotlin 侧 init 没带 filesDir）".to_string())
        } else {
            Ok(d)
        }
    })
}

fn settings_dto() -> Result<SettingsDto, String> {
    with_ctx(|ctx| Ok(SettingsDto::from(&ctx.settings)))
}

fn settings_set(args: &Value) -> Result<Value, String> {
    let (mut next, dir) = with_ctx(|ctx| Ok((ctx.settings.clone(), ctx.files_dir.clone())))?;
    if let Some(v) = args.get("baseUrl").and_then(Value::as_str) {
        next.base_url = v.trim().to_string();
    }
    if let Some(v) = args.get("pageLimit").and_then(Value::as_i64) {
        next.page_limit = v;
    }
    if let Some(v) = args.get("proxyImages").and_then(Value::as_bool) {
        next.proxy_images = v;
    }
    if let Some(v) = args.get("theme").and_then(Value::as_str) {
        next.theme = v.to_string();
    }
    if let Some(v) = args.get("debug").and_then(Value::as_bool) {
        next.debug = v;
    }
    if let Some(v) = args.get("preTranslate").and_then(Value::as_bool) {
        next.pre_translate = v;
    }
    next.normalize();
    next.save(&dir)?;
    debuglog::set_enabled(next.debug);
    let dto = SettingsDto::from(&next);
    with_ctx_mut(|ctx| {
        ctx.settings = next;
        Ok(())
    })?;
    Ok(json!(dto))
}

// ---------------------------------------------------------------- 小工具

fn to_value<T: serde::Serialize>(v: &T) -> Result<Value, String> {
    serde_json::to_value(v).map_err(|e| format!("序列化失败：{e}"))
}

fn str_arg(args: &Value, key: &str) -> Option<String> {
    args.get(key).and_then(Value::as_str).map(|s| s.to_string())
}

/// 取一组整数：`[1,2,3]` 或 `"1,2,3"` 都收（Kotlin 侧两种写法都常见）
fn nums_arg(args: &Value, key: &str) -> Vec<i64> {
    match args.get(key) {
        Some(Value::Array(a)) => a
            .iter()
            .filter_map(|v| {
                v.as_i64()
                    .or_else(|| v.as_str().and_then(|s| s.trim().parse::<i64>().ok()))
            })
            .filter(|n| *n > 0)
            .collect(),
        Some(Value::String(s)) => s
            .split(',')
            .filter_map(|x| x.trim().parse::<i64>().ok())
            .filter(|n| *n > 0)
            .collect(),
        _ => Vec::new(),
    }
}

fn int_arg(args: &Value, key: &str) -> Option<i64> {
    args.get(key).and_then(|v| {
        v.as_i64()
            .or_else(|| v.as_str().and_then(|s| s.trim().parse::<i64>().ok()))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 这些测试共用进程级状态（CTX），必须串行 + 每个用例先清空
    static TEST_LOCK: Mutex<()> = Mutex::new(());

    fn lock() -> std::sync::MutexGuard<'static, ()> {
        TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn temp_dir(tag: &str) -> PathBuf {
        let mut p = std::env::temp_dir();
        p.push(format!("webtoon-core-test-{tag}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&p);
        std::fs::create_dir_all(&p).unwrap();
        p
    }

    fn reset() {
        *CTX.lock().unwrap_or_else(|e| e.into_inner()) = None;
    }

    #[test]
    fn call_before_init_is_a_clean_error() {
        let _g = lock();
        reset();
        let out: Value = serde_json::from_str(&call("board", "{}")).unwrap();
        assert_eq!(out["ok"], false);
        assert!(out["error"].as_str().unwrap().contains("init"));
    }

    #[test]
    fn init_creates_settings_and_persists() {
        let _g = lock();
        reset();
        let dir = temp_dir("init");
        let args =
            json!({ "filesDir": dir.to_string_lossy(), "defaultBaseUrl": "http://10.0.0.5:8787/" });
        let out: Value = serde_json::from_str(&call("init", &args.to_string())).unwrap();
        assert_eq!(out["ok"], true, "init 应当成功：{out}");
        assert_eq!(out["data"]["baseUrl"], "http://10.0.0.5:8787");
        assert_eq!(out["data"]["version"], VERSION);
        // 落盘了就能被下一次启动读回来
        let again = Settings::load(&dir);
        assert_eq!(again.base_url, "http://10.0.0.5:8787");
        assert!(Settings::path_in(&dir).exists());
    }

    #[test]
    fn settings_set_round_trips() {
        let _g = lock();
        reset();
        let dir = temp_dir("set");
        let _ = call(
            "init",
            &json!({ "filesDir": dir.to_string_lossy() }).to_string(),
        );
        let out: Value = serde_json::from_str(&call(
            "settings.set",
            &json!({ "baseUrl": "http://192.168.0.9:8787", "pageLimit": 999, "theme": "dark" })
                .to_string(),
        ))
        .unwrap();
        assert_eq!(out["ok"], true);
        assert_eq!(out["data"]["baseUrl"], "http://192.168.0.9:8787");
        // 上限裁剪：1..=60
        assert_eq!(out["data"]["pageLimit"], 60);
        assert_eq!(out["data"]["theme"], "dark");
    }

    #[test]
    fn unknown_method_is_reported() {
        let _g = lock();
        reset();
        let out: Value = serde_json::from_str(&call("nope", "{}")).unwrap();
        assert_eq!(out["ok"], false);
        assert!(out["error"].as_str().unwrap().contains("nope"));
    }

    #[test]
    fn broken_args_do_not_panic() {
        let _g = lock();
        reset();
        let out: Value = serde_json::from_str(&call("board", "{oops")).unwrap();
        assert_eq!(out["ok"], false); // 先报没初始化，而不是崩
    }

    #[test]
    fn version_is_exposed() {
        let _g = lock();
        reset();
        let out: Value = serde_json::from_str(&call("version", "{}")).unwrap();
        assert_eq!(out["ok"], true);
        assert_eq!(out["data"]["version"], VERSION);
    }
}
