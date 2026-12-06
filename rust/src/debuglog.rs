//! 调试日志：只在「调试模式」打开时记录，环形缓冲留在内存里。
//!
//! 为什么要在 Rust 侧记：App 里能出错的地方九成在这里（连接、解析、地址改写、
//! 下载），Kotlin 只看得到一句 error。开调试模式后，设置页能直接看到最近 300 条
//! 请求：方法/URL/耗时/成功与否/错误原文，不用连电脑抓日志。
//!
//! 关掉时 record 只是读一个 atomic，几乎零成本。

use crate::model::{DebugEntryDto, DebugLogDto};
use once_cell::sync::Lazy;
use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

/// 留多少条：够看清一次失败的前后文，又不至于把内存吃掉
const MAX_ENTRIES: usize = 300;
/// 单条正文上限：错误体可能几百 KB，截断后再存
const MAX_TEXT: usize = 400;

static ENABLED: AtomicBool = AtomicBool::new(false);
static ENTRIES: Lazy<Mutex<VecDeque<DebugEntryDto>>> = Lazy::new(|| Mutex::new(VecDeque::new()));

pub fn set_enabled(on: bool) {
    ENABLED.store(on, Ordering::Relaxed);
    if !on {
        // 关掉就把旧的清掉：下次打开看到的是新一轮，不会翻到几天前的噪音
        if let Ok(mut q) = ENTRIES.lock() {
            q.clear();
        }
    }
}

pub fn enabled() -> bool {
    ENABLED.load(Ordering::Relaxed)
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// 超长正文截断后加省略号（按字符算，韩文不会被切在半字节上）
fn clip(text: &str) -> String {
    if text.chars().count() > MAX_TEXT {
        text.chars().take(MAX_TEXT).collect::<String>() + "…"
    } else {
        text.to_string()
    }
}

/// 记一条。scope 一般是 GET / POST / IMG / 方法名。
pub fn record(scope: &str, ms: u128, ok: bool, text: &str) {
    if !enabled() {
        return;
    }
    let text = clip(text);
    let entry = DebugEntryDto {
        at: now_ms(),
        scope: scope.to_string(),
        ms: ms as u64,
        ok,
        text,
    };
    if let Ok(mut q) = ENTRIES.lock() {
        q.push_back(entry);
        while q.len() > MAX_ENTRIES {
            q.pop_front();
        }
    }
}

/// 最新的排在最前面（UI 直接从上往下读）
pub fn snapshot() -> Vec<DebugEntryDto> {
    ENTRIES
        .lock()
        .map(|q| q.iter().rev().cloned().collect())
        .unwrap_or_default()
}

/// 给 Kotlin 的整包结构（开关 + 最新条目）
pub fn snapshot_dto() -> DebugLogDto {
    DebugLogDto {
        enabled: enabled(),
        entries: snapshot(),
    }
}

pub fn clear() {
    if let Ok(mut q) = ENTRIES.lock() {
        q.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn records_only_when_enabled_and_keeps_newest_first() {
        set_enabled(false);
        record("GET", 3, true, "关着的时候不记");
        assert!(snapshot().is_empty());

        set_enabled(true);
        record("GET", 5, true, "第一条");
        record("POST", 9, false, "第二条");
        let got = snapshot();
        assert_eq!(got.len(), 2);
        assert_eq!(got[0].scope, "POST");
        assert_eq!(got[0].ms, 9);
        assert!(!got[0].ok);
        assert_eq!(got[1].text, "第一条");

        // 关掉会顺带清空
        set_enabled(false);
        assert!(snapshot().is_empty());
    }

    /// 截断走纯函数：不碰全局缓冲，测试之间不会互相干扰
    #[test]
    fn long_text_is_truncated() {
        assert_eq!(clip("短"), "短");
        let long = "가".repeat(MAX_TEXT * 2);
        let got = clip(&long);
        assert_eq!(got.chars().count(), MAX_TEXT + 1); // 加上省略号
        assert!(got.ends_with('…'));
    }
}
