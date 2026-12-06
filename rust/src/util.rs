//! 纯函数小工具：URL 编码、体积格式化、访问状态文案、分页裁剪。
//!
//! 这些逻辑放在 Rust 而不是 Kotlin，是为了「一套规则、安卓端和 Web 面板一致」，
//! 也顺便让它们能在主机上被 `cargo test` 直接覆盖（不需要模拟器）。

/// 把字符串按 RFC 3986 unreserved 之外全部百分号编码。
/// 用途：拼 `/api/img?u=<封面地址>`，地址里带 `:` `/` `?` `&`，不编码就会被后端截断。
pub fn encode_component(s: &str) -> String {
    let mut out = String::with_capacity(s.len() * 3);
    for b in s.as_bytes() {
        let keep = matches!(b,
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~');
        if keep {
            out.push(*b as char);
        } else {
            out.push('%');
            out.push_str(&format!("{:02X}", b));
        }
    }
    out
}

/// 人类可读体积：0 B / 999 B / 1.4 KB / 12.3 MB / 1.1 GB
pub fn human_bytes(bytes: u64) -> String {
    const KB: f64 = 1024.0;
    let b = bytes as f64;
    if bytes < 1024 {
        return format!("{bytes} B");
    }
    if b < KB * KB {
        return format!("{:.1} KB", b / KB);
    }
    if b < KB * KB * KB {
        return format!("{:.1} MB", b / (KB * KB));
    }
    format!("{:.1} GB", b / (KB * KB * KB))
}

/// 后端 `access` 字段 → 中文提示。未知值原样透出，方便排错。
pub fn access_text(access: &str) -> String {
    match access {
        "ok" => "可读".to_string(),
        "login_required" => "需登录".to_string(),
        "age_restricted" => "需成人验证".to_string(),
        "paid" => "付费内容".to_string(),
        "daily_pass" => "每日券限制".to_string(),
        "not_found" => "不存在".to_string(),
        "error" => "请求失败".to_string(),
        "" => "未知状态".to_string(),
        other => format!("不可访问（{other}）"),
    }
}

/// 页码至少 1
pub fn clamp_page(page: i64) -> i64 {
    page.max(1)
}

/// 每页条数：0/负数取默认，超出上限直接夹住（UI 传错也不会把后端拖垮）
pub fn clamp_limit(limit: i64, default: i64) -> i64 {
    let picked = if limit <= 0 { default } else { limit };
    picked.clamp(1, 60)
}

/// 后端地址归一化：去空白、去尾部 `/`、补协议
pub fn normalize_base(raw: &str) -> String {
    let mut s = raw.trim().to_string();
    if s.is_empty() {
        return s;
    }
    if !s.starts_with("http://") && !s.starts_with("https://") {
        s = format!("http://{s}");
    }
    while s.ends_with('/') {
        s.pop();
    }
    s
}

/// 后端给的相对路径（`/files/…`）补成绝对地址。
///
/// 浏览器里 `/files/x.jpg` 能直接取到，手机端没有 origin 可依赖：Coil 拿到的
/// 必须是一整条 URL，否则图片永远加载不出来（本地库「有翻译没图」就是这么来的）。
pub fn absolutize(base: &str, path: &str) -> String {
    let path = path.trim();
    if path.is_empty() {
        return String::new();
    }
    if path.starts_with("http://") || path.starts_with("https://") || path.starts_with("file:") {
        return path.to_string();
    }
    let base = base.trim_end_matches('/');
    if base.is_empty() {
        return path.to_string();
    }
    format!("{base}/{}", path.trim_start_matches('/'))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn absolutize_prefixes_relative_paths() {
        assert_eq!(
            absolutize("http://h:8787", "/files/a.jpg"),
            "http://h:8787/files/a.jpg"
        );
        assert_eq!(
            absolutize("http://h:8787/", "files/a.jpg"),
            "http://h:8787/files/a.jpg"
        );
        // 已经是绝对地址就别动（远程阅读的 /api/img?u=… 走这条）
        assert_eq!(
            absolutize("http://h:8787", "https://x/y.jpg"),
            "https://x/y.jpg"
        );
        assert_eq!(absolutize("", "/files/a.jpg"), "/files/a.jpg");
        assert_eq!(absolutize("http://h:8787", "   "), "");
    }

    #[test]
    fn encode_keeps_unreserved_and_escapes_the_rest() {
        assert_eq!(encode_component("abc-_.~"), "abc-_.~");
        assert_eq!(encode_component("a b"), "a%20b");
        assert_eq!(
            encode_component("https://img/a.jpg?x=1&y=2"),
            "https%3A%2F%2Fimg%2Fa.jpg%3Fx%3D1%26y%3D2"
        );
        // 韩文按 UTF-8 字节编码
        assert_eq!(encode_component("가"), "%EA%B0%80");
    }

    #[test]
    fn human_bytes_scales() {
        assert_eq!(human_bytes(0), "0 B");
        assert_eq!(human_bytes(1023), "1023 B");
        assert_eq!(human_bytes(1024), "1.0 KB");
        assert_eq!(human_bytes(1024 * 1024 * 3 / 2), "1.5 MB");
        assert_eq!(human_bytes(1024 * 1024 * 1024 * 2), "2.0 GB");
    }

    #[test]
    fn access_text_maps_known_states() {
        assert_eq!(access_text("ok"), "可读");
        assert_eq!(access_text("paid"), "付费内容");
        assert_eq!(
            access_text("weird_new_state"),
            "不可访问（weird_new_state）"
        );
        assert_eq!(access_text(""), "未知状态");
    }

    #[test]
    fn limits_are_clamped() {
        assert_eq!(clamp_page(0), 1);
        assert_eq!(clamp_page(-7), 1);
        assert_eq!(clamp_page(3), 3);
        assert_eq!(clamp_limit(0, 24), 24);
        assert_eq!(clamp_limit(-5, 24), 24);
        assert_eq!(clamp_limit(999, 24), 60);
        assert_eq!(clamp_limit(12, 24), 12);
    }

    #[test]
    fn base_url_is_normalized() {
        assert_eq!(
            normalize_base(" 192.168.0.100:8787/ "),
            "http://192.168.0.100:8787"
        );
        assert_eq!(normalize_base("https://a.example///"), "https://a.example");
        assert_eq!(normalize_base(""), "");
    }
}
