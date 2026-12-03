package moe.rui.webtoon.ui

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 让阅读页能收起 / 恢复外壳（TopAppBar + 底部导航）。
 *
 * 用法：嵌在 WebtoonApp 里的页面调 `LocalImmersiveBars.current(false)` 进入沉浸，
 * 退出时记得恢复。默认是空实现，单独预览某个屏幕时不会炸。
 */
val LocalImmersiveBars = staticCompositionLocalOf<(Boolean) -> Unit> { { _ -> } }
