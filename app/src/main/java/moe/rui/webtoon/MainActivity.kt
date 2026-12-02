package moe.rui.webtoon

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rui.webtoon.ui.WebtoonApp
import moe.rui.webtoon.ui.WebtoonViewModel
import moe.rui.webtoon.ui.theme.WebtoonTheme

/**
 * 唯一入口。UI 侧没有业务逻辑：
 *   * 网络/解析/设置持久化/图片地址改写 → Rust（`libwebtoon_core.so`，JNI）
 *   * 这一层只把状态画出来、把点击转成 ViewModel 调用
 */
class MainActivity : ComponentActivity() {

    private val vm: WebtoonViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            WebtoonTheme(theme = settings.theme) {
                WebtoonApp(vm)
            }
        }
    }
}
