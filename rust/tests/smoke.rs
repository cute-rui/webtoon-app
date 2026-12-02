//! 集成测试：验证 crate 作为 rlib 对外暴露的 API（也就是 JNI 那一层的实际行为）。
//!
//! 只测不依赖网络/全局状态的部分 —— 这些在 CI 的 `cargo test` 里必过；
//! 网络相关逻辑靠 `model` 模块里的样张测试覆盖，避免 CI 去连真实后端。

#[test]
fn version_envelope() {
    let raw = webtoon_core::call("version", "");
    let v: serde_json::Value = serde_json::from_str(&raw).expect("必须是合法 JSON");
    assert_eq!(v["ok"], true);
    assert_eq!(v["data"]["version"], env!("CARGO_PKG_VERSION"));
}

#[test]
fn unknown_method_returns_error_envelope() {
    let raw = webtoon_core::call("definitely-not-a-method", "{}");
    let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
    assert_eq!(v["ok"], false);
    assert!(v["error"]
        .as_str()
        .unwrap()
        .contains("definitely-not-a-method"));
}

#[test]
fn public_helpers_are_usable_from_kotlin_boundary() {
    // 这两个函数在 lib.rs 里 re-export，JNI 之外的调用方（测试/工具）也能直接用
    assert_eq!(webtoon_core::human_bytes(2048), "2.0 KB");
    assert_eq!(webtoon_core::encode_component("a b"), "a%20b");
}
