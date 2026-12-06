//! 客户端设置：后端地址、每页条数、图片是否走代理、主题。
//!
//! 存在应用私有目录（Kotlin 传进来的 `filesDir`）下的 JSON 文件里，
//! 由 Rust 读写 —— UI 只负责把输入框里的字符串递进来。

use crate::util;
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};

/// 默认后端：面板一般就跑在局域网这台机器上，用户可在设置页改
pub const DEFAULT_BASE: &str = "http://192.168.0.100:8787";
const FILE_NAME: &str = "webtoon-settings.json";

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Settings {
    pub base_url: String,
    pub page_limit: i64,
    /// 封面/原图是否改写成 `{base}/api/img?u=...`（后端代取，手机端不必直连 Naver CDN）
    pub proxy_images: bool,
    /// system | light | dark
    pub theme: String,
    /// 调试模式：在设置页直接看最近的请求/错误（Rust 侧环形缓冲）
    pub debug: bool,
    /// 预翻译：打开阅读页就自动让后端把这集译完，不等用户开「译注」。
    /// 默认开 —— 打开一话就该看到中文，而不是先看到一个「点一下让后端翻译」的提示。
    pub pre_translate: bool,
    /// 配置版本：加字段 / 改默认值时 +1，读配置时按它做一次性迁移。
    /// 必须显式 serde(default)：结构体上是 #[serde(default)]，缺字段会填
    /// Settings::default() 的值（已经是最新版本），等于永远不迁移。
    #[serde(default)]
    pub rev: i64,
}

/// 当前配置版本。改默认值时必须 +1，否则老用户的旧值会一直留着
const SETTINGS_REV: i64 = 2;

impl Default for Settings {
    fn default() -> Self {
        Self {
            base_url: DEFAULT_BASE.to_string(),
            page_limit: 24,
            proxy_images: true,
            theme: "system".to_string(),
            debug: false,
            pre_translate: true,
            rev: SETTINGS_REV,
        }
    }
}

impl Settings {
    pub fn path_in(dir: &Path) -> PathBuf {
        dir.join(FILE_NAME)
    }

    /// 读配置；文件不存在 / 坏掉都退回默认值（App 不该因为设置文件坏了打不开）
    pub fn load(dir: &Path) -> Self {
        if dir.as_os_str().is_empty() {
            return Self::default();
        }
        let mut s = std::fs::read_to_string(Self::path_in(dir))
            .ok()
            .and_then(|raw| serde_json::from_str::<Settings>(&raw).ok())
            .unwrap_or_default();
        s.migrate();
        s
    }

    /// 老配置迁移（一次性，按 rev 判断）
    ///
    /// rev < 2 的版本里「预翻译」默认关，装完就一直是关的；现在默认开，
    /// 老配置也跟着开一次 —— 想关的人自己关，不用去翻版本差异。
    fn migrate(&mut self) {
        if self.rev < SETTINGS_REV {
            self.pre_translate = true;
            self.rev = SETTINGS_REV;
        }
    }

    pub fn save(&self, dir: &Path) -> Result<(), String> {
        if dir.as_os_str().is_empty() {
            return Ok(());
        }
        std::fs::create_dir_all(dir).map_err(|e| format!("写设置失败（建目录）：{e}"))?;
        let body =
            serde_json::to_string_pretty(self).map_err(|e| format!("写设置失败（序列化）：{e}"))?;
        std::fs::write(Self::path_in(dir), body).map_err(|e| format!("写设置失败：{e}"))
    }

    /// 归一化：地址去尾斜杠补协议、每页条数夹到 1..=60、主题只认三个值
    pub fn normalize(&mut self) {
        self.base_url = util::normalize_base(&self.base_url);
        self.page_limit = self.page_limit.clamp(1, 60);
        if !matches!(self.theme.as_str(), "system" | "light" | "dark") {
            self.theme = "system".to_string();
        }
    }
}

/// 给 Kotlin 的扁平结构（字段名 camelCase，和 JS/Compose 一致）
#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SettingsDto {
    pub base_url: String,
    pub page_limit: i64,
    pub proxy_images: bool,
    pub theme: String,
    pub debug: bool,
    pub pre_translate: bool,
}

impl From<&Settings> for SettingsDto {
    fn from(s: &Settings) -> Self {
        Self {
            base_url: s.base_url.clone(),
            page_limit: s.page_limit,
            proxy_images: s.proxy_images,
            theme: s.theme.clone(),
            debug: s.debug,
            pre_translate: s.pre_translate,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_dir(tag: &str) -> PathBuf {
        let mut p = std::env::temp_dir();
        p.push(format!("webtoon-settings-{tag}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&p);
        p
    }

    #[test]
    fn defaults_are_sane() {
        let s = Settings::default();
        assert_eq!(s.page_limit, 24);
        assert!(s.proxy_images);
        assert_eq!(s.theme, "system");
        assert!(!s.debug);
        // 打开阅读页就该看到中文，不该先看到「点一下让后端翻译」
        assert!(s.pre_translate);
        assert_eq!(s.rev, SETTINGS_REV);
        assert!(s.base_url.starts_with("http://"));
    }

    #[test]
    fn save_then_load_round_trip() {
        let dir = temp_dir("roundtrip");
        let s = Settings {
            base_url: "http://10.1.2.3:8787/".into(),
            page_limit: 30,
            debug: true,
            ..Settings::default()
        };
        s.save(&dir).unwrap();
        let back = Settings::load(&dir);
        assert_eq!(back.base_url, "http://10.1.2.3:8787/"); // 原始值落盘，归一化由调用方做
        assert_eq!(back.page_limit, 30);
        assert!(back.debug);
        assert!(Settings::path_in(&dir).exists());
    }

    #[test]
    fn normalize_fixes_dirty_input() {
        let mut s = Settings {
            base_url: "  192.168.0.2:8787//  ".into(),
            page_limit: 1000,
            proxy_images: false,
            theme: "neon".into(),
            ..Settings::default()
        };
        s.normalize();
        assert_eq!(s.base_url, "http://192.168.0.2:8787");
        assert_eq!(s.page_limit, 60);
        assert_eq!(s.theme, "system");
        assert!(!s.proxy_images);
    }

    /// 老版本写下的 false 会被迁移成 true，而不是永远关着
    #[test]
    fn old_settings_get_pre_translate_on() {
        let dir = temp_dir("migrate");
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(
            Settings::path_in(&dir),
            br#"{"baseUrl":"http://10.0.0.9:8787","pageLimit":24,"proxyImages":true,"theme":"dark","preTranslate":false}"#,
        )
        .unwrap();
        let s = Settings::load(&dir);
        assert!(s.pre_translate);
        assert_eq!(s.rev, SETTINGS_REV);
        // 其它设置不能被迁移顺手改掉
        assert_eq!(s.theme, "dark");
        assert_eq!(s.base_url, "http://10.0.0.9:8787");
    }

    /// 已经是新版本的 false 要尊重它（用户自己关的）
    #[test]
    fn explicit_off_stays_off() {
        let dir = temp_dir("keepoff");
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(
            Settings::path_in(&dir),
            br#"{"theme":"light","preTranslate":false,"rev":2}"#,
        )
        .unwrap();
        let s = Settings::load(&dir);
        assert!(!s.pre_translate);
    }

    #[test]
    fn broken_file_falls_back_to_defaults() {
        let dir = temp_dir("broken");
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(Settings::path_in(&dir), b"{not json").unwrap();
        let s = Settings::load(&dir);
        assert_eq!(s.page_limit, 24);
    }

    #[test]
    fn empty_dir_save_is_a_noop() {
        let s = Settings::default();
        assert!(s.save(Path::new("")).is_ok());
    }
}
