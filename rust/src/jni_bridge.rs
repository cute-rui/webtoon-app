//! 唯一的 JNI 出口。
//!
//! Kotlin 侧只认一个方法（`RustBridge.nativeCall`），字符串进、字符串出：
//! 这样跨语言边界上永远不会有"对象生命周期/引用表/局部引用泄漏"这类问题。
//!
//! 对应 Kotlin：
//! ```kotlin
//! object RustBridge {
//!     init { System.loadLibrary("webtoon_core") }
//!     private external fun nativeCall(method: String, args: String): String
//! }
//! ```

#[cfg(target_os = "android")]
use jni::objects::{JObject, JString};
#[cfg(target_os = "android")]
use jni::sys::jstring;
#[cfg(target_os = "android")]
use jni::JNIEnv;

/// Java 方法签名：`moe.rui.webtoon.core.RustBridge.nativeCall(String, String): String`
///
/// Kotlin 侧是 `object RustBridge { external fun nativeCall(...) }` —— 实例方法，
/// 所以第二个参数是 `jobject`（那个单例本身），不是 `jclass`。
///
/// 注意函数名必须是 `Java_<包名下划线化>_<类名>_<方法名>`；JNI 里 `_` 是转义符，
/// 包名里的下划线本来要写成 `_1`，这里包名 `moe.rui.webtoon.core` 没有下划线，安全。
#[cfg(target_os = "android")]
#[no_mangle]
#[allow(non_snake_case)]
pub extern "system" fn Java_moe_rui_webtoon_core_RustBridge_nativeCall<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    method: JString<'local>,
    args: JString<'local>,
) -> jstring {
    // 取字符串失败（理论上只可能是 OOM）就当空参数，交给上层报错，绝不 panic 穿回 Java
    let method: String = env
        .get_string(&method)
        .map(|s| s.into())
        .unwrap_or_default();
    let args: String = env
        .get_string(&args)
        .map(|s| s.into())
        .unwrap_or_else(|_| "{}".to_string());

    let out = crate::call(&method, &args);

    match env.new_string(out) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
