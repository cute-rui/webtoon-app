package moe.rui.webtoon.core

import android.util.Log

/**
 * Rust 核心的唯一入口。
 *
 * 约定：字符串进、字符串出，永远是同一个信封
 * `{"ok":true,"data":...}` / `{"ok":false,"error":"..."}`。
 * 好处是 JNI 边界上没有对象生命周期、局部引用表、异常跨语言传播这些问题。
 *
 * 本地不编译 App：`.so` 由 CI 用 cargo-ndk 交叉编译后放进 `app/src/main/jniLibs/`。
 */
object RustBridge {
    private const val LIB = "webtoon_core"

    // 注意：块体最后一行决定 Result 的类型，这里必须显式给 true，
    // 否则是 Result<Unit>，getOrElse 的返回值就对不上 Boolean 了
    private val loaded: Boolean = runCatching {
        System.loadLibrary(LIB)
        true
    }.getOrElse { err ->
        Log.e("RustBridge", "lib$LIB.so 加载失败：${err.message}")
        false
    }

    /** 用于设置页展示"Rust 核心：已加载 / 缺失" */
    val available: Boolean get() = loaded

    // 实例方法：Rust 侧第二个参数是 jobject（这个 object 单例），不是 jclass
    private external fun nativeCall(method: String, args: String): String

    fun call(method: String, args: String = "{}"): String {
        if (!loaded) {
            return failure("Rust 核心未加载（lib$LIB.so 缺失；用 CI 产物，或先跑 scripts/build-rust-android.sh）")
        }
        return runCatching { nativeCall(method, args) }.getOrElse { t ->
            failure("JNI 调用异常：${t::class.java.simpleName} ${t.message ?: ""}".trim())
        }
    }

    private fun failure(message: String): String =
        """{"ok":false,"error":"${message.replace("\\", "/").replace("\"", "'")}"}"""
}
