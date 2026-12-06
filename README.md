# webtoon-app

[![ci](https://github.com/cute-rui/webtoon-app/actions/workflows/ci.yml/badge.svg)](https://github.com/cute-rui/webtoon-app/actions/workflows/ci.yml)

Android 原生客户端：**UI 用 Kotlin + Jetpack Compose，其余尽可能全在 Rust 里**，通过一层 JNI 对接。
配套的后端是 [`cute-rui/webtoon-backend`](https://github.com/cute-rui/webtoon-backend)（那个项目负责抓取、翻译、术语表、WebDAV 存储）。

> 这个仓库**不在本机编译**：编译、交叉编译、APK 打包、单元测试全部由 GitHub Actions 完成。
> 本机只允许跑 Rust 的 `cargo test`（纯主机逻辑，不需要 Android SDK / NDK）。

---

## 1. 分工：谁做什么

| 层 | 语言 | 负责 |
| --- | --- | --- |
| UI | Kotlin / Compose | 列表、卡片、图片、导航、输入框、主题、状态渲染 |
| 业务 | **Rust**（`libwebtoon_core.so`） | HTTP 客户端、JSON 模型与容错解析、后端地址与设置持久化、图片地址改写（走 `/api/img` 代理）、访问状态→中文文案、分页/上限裁剪、错误归一化、panic 兜底 |
| 契约 | JNI + JSON 字符串 | `nativeCall(method, argsJson) -> envelopeJson`，一个方法进、一个信封出 |

Kotlin 侧**没有** OkHttp/Retrofit/kotlinx-serialization 网络栈：只有 `RustBridge`（`external fun`）和 `Repo`（拆信封、转成 `StateFlow`）。图片用 Coil 加载，地址已经是 Rust 改写过的后端代理，手机不直连 Naver CDN。

```
┌──────────────────────── App (Kotlin/Compose) ────────────────────────┐
│ MainActivity → WebtoonViewModel(StateFlow) → Screens                 │
│                     │                                                 │
│                     └─ Repo ── RustBridge.nativeCall(method, args) ───┼──┐
└──────────────────────────────────────────────────────────────────────┘  │ JNI
                                                                          ▼
┌──────────────────────── libwebtoon_core.so (Rust) ───────────────────┐
│ call() → dispatch() → api.rs (ureq + rustls)  ── HTTP ──► 后端        │
│                     └→ model.rs（解析 + 地址改写 + 文案 + 体积）        │
│                     └→ settings.rs（filesDir/webtoon-settings.json）  │
└──────────────────────────────────────────────────────────────────────┘
```

---

## 2. 目录

```
app/                       Android 应用模块（Compose）
  src/main/java/moe/rui/webtoon/
    MainActivity.kt        唯一 Activity
    core/RustBridge.kt     JNI 入口（字符串进出 + 错误兜底）
    core/Repo.kt           拆信封 → DTO，唯一"调 Rust"的地方
    data/Dto.kt            与 Rust 输出一一对应的 @Serializable 模型
    ui/WebtoonViewModel.kt 状态（StateFlow）+ 调用
    ui/WebtoonApp.kt       Scaffold + 底部导航 + NavHost
    ui/screens/*.kt        推荐榜 / 搜索 / 作品详情 / 阅读 / 本地库 / 设置
    ui/components/*.kt     封面、加载、错误、空态、标签
  src/test/…              JVM 单测（DTO 契约 + 信封解析）
rust/                      Rust 核心（cdylib + rlib）
  src/lib.rs               call()/dispatch()/上下文/设置
  src/api.rs               ureq 客户端 + 业务方法
  src/model.rs             后端 JSON → App DTO（含样张测试）
  src/settings.rs          设置读写与归一化
  src/util.rs              百分号编码 / 体积 / 访问状态 / 分页裁剪
  src/jni_bridge.rs        Java_moe_rui_webtoon_core_RustBridge_nativeCall
  samples/*.json           真实后端响应样张（测试用）
  tests/smoke.rs           对外 API 冒烟
scripts/build-rust-android.sh   cargo-ndk 交叉编译（CI 调用）
.github/workflows/ci.yml        rust 测试 + APK 构建
```

---

## 3. Rust ↔ Kotlin 契约

所有方法返回同一个信封：`{"ok":true,"data":…}` / `{"ok":false,"error":"…"}`。
Kotlin 侧 `Repo.parse<T>()` 统一拆包，`!ok` 时抛 `RepoException(message)`。

| method | args | data |
| --- | --- | --- |
| `init` | `{filesDir, defaultBaseUrl}` | `{version, settings}` |
| `settings.get` | `{}` | `SettingsDto` |
| `settings.set` | `{baseUrl?, pageLimit?, proxyImages?, theme?, debug?, preTranslate?}` | `SettingsDto` |
| `settings.remote.get` | `{}` | `BackendSettingsDto`（后端面板设置里 App 也管的几项：识图 / 预翻译 / 审校 / 翻译） |
| `settings.remote.set` | `{patch}` | 同上（先读整份设置、只覆盖 patch 里的键再写回，WebDAV/限速等字段不会被清掉） |
| `health` | `{}` | `{version, uptimeSecs, storage, baseUrl, remoteBase}` |
| `board` | `{tab, page, limit}` | `{tab,page,limit,total,totalPages,items[]}` |
| `search` | `{q, page}` | `{keyword,page,total,totalPages,items[]}` |
| `title` | `{titleId, page}` | 作品元信息 + 该页单集；返回的 `page` 以服务器为准（越界会变成最后一页） |
| `episode` | `{titleId, no}` | `{access, accessText, subtitle, images[]}` |
| `library` | `{}` | `{totalBytes,totalHuman,storage,items[]}`（每项多带 `pages` / `translated`：这部作品已知页数与已译页数，后端读缓存算，不联网） |
| `library.episodes` | `{dir}` | `{dir,storage,episodes[]}`（每集多带 `no` / `pages` / `translated`：这一集的翻译覆盖） |
| `episode.files` | `{titleId, no}` | `{count,dir,files[],bytes}`（手机里已存的图，按页序号排好）。只读磁盘：老版本「存到手机」下过的几集，阅读仍然走本地文件 |
| `download.start` | `{titleId, nos}` | `DownloadJobDto`（把这些集交给**后端**下载，落点是后端的本地库；`nos` 收数组或 `"1,2,3"`） |
| `download.job` | `{id}` | `DownloadJobDto`（任务进度，`episodes[]` 带每集 张数/总张数） |
| `download.cancel` | `{id}` | `{ok, id}`（已下的图留在库里） |
| `library.check` | `{titleId}` | `{titleId, dir, episodes[{no,images,bytes,local}]}`（后端本地库里这部作品可读哪几集；`images` 是总页数、`local` 是已落地页数。只读磁盘 + manifest） |
| `translate.start` | `{titleId, nos}` | 后端补译任务（把这几个集交给后端的**全局队列**；返回里 `status` 可能是 `queued` + `queuePosition/queueLength`） |
| `debug.get` | `{}` | `{enabled, entries[]}`（每次请求的方法/地址/耗时/错误原文，最新在前，最多 300 条） |
| `debug.clear` | `{}` | 同上（清空后返回空列表） |
| `jobs` | `{}` | `JobDto[]` |
| `glossary` | `{titleId}` | `{titleId,count,rev,terms[]}` |
| `update.check` | `{current, repo?, base?}` | `UpdateInfoDto`（GitHub 最新 release 对比当前版本） |
| `corpus.titles` | `{}` | `{root, items[]}`（哪些作品已有落盘语料：集/页/已译/句对/术语/审校） |
| `corpus.get` | `{titleId, no?, q?, limit?}` | `CorpusDto`（terms / recent / sentences / reviews / totals / matched） |
| `corpus.md` | `{titleId, limit?}` | `{markdown}`（整份语料库文档原文） |
| `update.download` | `{url, path}` | `{path, bytes}` |

`tab` 取值：`ranking / weekday / new / finished / genre / brand / daily`（Rust 侧校验，未知值直接报错，不发请求）。

---

## 4. 默认配置

- 默认后端：`http://192.168.0.100:8787`（设置页可改，写进 `filesDir/webtoon-settings.json`）
- 明文 HTTP：`AndroidManifest` 里 `usesCleartextTraffic="true"`，因为局域网后端一般没有证书
- 图片代理：默认开（`proxyImages=true`）→ 封面/原图变成 `{base}/api/img?u=…`
- 预翻译：默认开（`preTranslate=true`）；打开阅读页就让后端把这集译完，不必先点「译注」，也不用再点「预翻译」
- 调试模式：默认关（`debug=false`）；开了之后 Rust 侧记下每次请求，设置页 →「查看调试日志」
- 离线图片：`filesDir/episodes/<titleId>/<0001>/`，页序号即文件名（`0001.jpg`…），
  下载过的一集阅读时直接用 `file://` 本地图，不再走网络

---

## 5. CI（本地不编译）

`.github/workflows/ci.yml` 两个 job：

1. **rust**（ubuntu-latest）
   `cargo fmt --check` → `cargo clippy -D warnings` → `cargo test --all-targets`
   *真正的 rust-only 测试*：URL 编码、体积文案、访问状态映射、分页裁剪、设置读写、后端样张解析、错误信封、panic 兜底。
2. **android**（`needs: rust`）
   JDK 17 → Android SDK + NDK 27 → `cargo-ndk` 交叉编译 `arm64-v8a / armeabi-v7a / x86_64` →
   `gradle :app:assembleDebug :app:testDebugUnitTest` → 上传 `webtoon-app-debug-apk` 与测试报告。

取 APK：仓库 **Actions → 最近一次 ci → Artifacts → `webtoon-app-debug-apk`**（约 20 MB，debug 签名，直接 `adb install`）。
每次构建还会顺手传 `unit-test-report`（JVM 单测 HTML 报告）和 `gradle-build-log`（排查用）。

当前状态：两个 job 均通过 —— rust 侧 `cargo fmt / clippy / test`（30 单测 + 3 集成），
android 侧 cargo-ndk 交叉编译 3 个 ABI + `assembleDebug` + `testDebugUnitTest`。

想在本机跑（不推荐，本仓约定不本地构建）：

```bash
# Rust 逻辑测试（不需要 Android 工具链）
cd rust && cargo test

# 真要出 APK（需要 JDK17 + Android SDK/NDK + cargo-ndk）
./scripts/build-rust-android.sh
gradle :app:assembleDebug
```

---

## 5.1 阅读页的沉浸模式

阅读页（`preview/{id}/{no}`）上下滑动时，顶部标题栏和底部导航会自动收起：

- **向下滑**（看后面的图）→ 顶栏/底栏动画收起，进入沉浸阅读；
- **向上滑** → 立刻回来；
- **退出这一页** → 一定恢复（`DisposableEffect` 兜底，不会把菜单留在外面）。

实现是 `LocalImmersiveBars`（CompositionLocal）+ `snapshotFlow { firstVisibleItemIndex to firstVisibleItemScrollOffset }` 判方向，
外壳用 `AnimatedVisibility` 收起，Scaffold 的 topBar/bottomBar 槽高度跟着动画走。

## 6. 发布（tag → GitHub Release）

推一个 `v*` 的 tag，CI 会自己建 Release 并把 APK 挂上去：

```bash
git tag v0.1.0
git push origin v0.1.0
```

| 触发 | 产物 | 去向 |
| --- | --- | --- |
| push 到 `main` / PR | `webtoon-app-0.0.0-<sha>-debug.apk` | Actions artifact（不出 Release） |
| push tag `v*` | `webtoon-app-<版本>.apk` + `.sha256` | **GitHub Release**（`generate_release_notes` 自动写变更）+ artifact |

- `versionName` = tag 去掉 `v`（`v1.2.3` → `1.2.3`），`versionCode` = workflow run number，都由 CI 通过环境变量注入 `app/build.gradle.kts`。
- tag 里带 `-`（如 `v0.1.0-rc1`）会标成 **pre-release**。
- ABI 打在同一个 universal APK 里：arm64-v8a / armeabi-v7a / x86_64。

### 签名

| 仓库 Secrets | 效果 |
| --- | --- |
| `KEYSTORE_BASE64` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD` | 用正式 keystore 签 release 包（推荐）。正式证书为 RSA 4096、有效期到 2057-11（指纹 `4C:5B:02:89…`），已通过 `./scripts/set-github-secrets.sh` 写入仓库 Secrets |
| 不配 | 退回 Android 默认 debug 签名（每次 runner 随机，只能装不能升级）——**本仓库已配好上面 4 个 Secrets，正常都走正式签名** |

优先级：`KEYSTORE_BASE64`（正式签名） > 仓库里的 `webtoon-signing.jks`（固定签名） > Android 默认 debug 签名（每次 runner 随机，仅能安装）。

> **升级须知**：`v0.1.0 ~ v0.1.4` 是各跑各的随机签名，互相覆盖安装会报「更新包与原有签名不一致」。
> 从 **v0.1.5** 起固定用仓库里那把证书，之后版本都能正常覆盖升级；第一次装 v0.1.5 时请先卸载旧版本。
>
> 仓库里的 keystore 是公开的（这个仓库是公开的），只适合自己侧载用；要发行就换成自己的正式签名：
> 按上表配 4 个 Secrets，注意 `KEYSTORE_BASE64` 一旦定了就别再换（换了就又要卸载重装）。

```bash
# 生成 keystore 并转成 base64 塞进 Secrets
keytool -genkeypair -v -keystore webtoon-release.jks -alias webtoon \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 webtoon-release.jks | pbcopy   # 或 xclip，粘到 KEYSTORE_BASE64
```

### 自更新（App 内检查 GitHub Release）

App 启动时静默查一次 GitHub 的 `releases/latest`（Rust 侧 `update.check`，匿名访问，限流 60 次/小时）：

- 有更高版本 → 顶部挂一条「新版本 vX · 下载中/已下载」，**并自动把 APK 下到 `cacheDir/update/`**；
- 点「安装」→ `FileProvider` 给系统安装器一个 `content://` 的 APK，覆盖安装（同签名，数据保留）；
- 点「忽略」→ 这一版不再提示，直到出现更高版本；
- 设置页「更新」区块可手动检查，并显示当前/最新版本与 Release 说明。

| method | args | data |
| --- | --- | --- |
| `update.check` | `{current, repo?, base?}` | `UpdateInfoDto`（`hasUpdate` 由 `version_newer` 判定，草稿/预发布不出提示） |
| `update.download` | `{url, path}` | `{path, bytes}` |

清单与权限：`REQUEST_INSTALL_PACKAGES` + `FILE_PROVIDER_PATHS`（`res/xml/file_paths.xml` 只放开 `update/`）。
首次安装系统会要一次「允许安装未知应用」；没允许时设置页会直接跳到那个开关页。


下载走 `update.download`：先写 `<path>.part` 再改名，断流不会留下半截包；失败自动重试 3 次，
读超时按大文件放宽到 120 秒（普通接口是 25 秒）。
只有**同一个签名**的包才能覆盖安装，所以自更新依赖仓库 Secrets 里那把固定 keystore（见上一节）。

## 5.2 本地库图片为什么曾经是空白

后端 `/api/library/episode` 给的是 **`/files/835753_…/001.jpg`** 这种相对路径 ——
浏览器会自动补 origin，手机端没有可补的东西。Coil 拿到不带 scheme 的地址直接当无效
model 丢掉，表现就是「本地库能列出集数、能显示译文覆盖，但一页图都出不来」。

修法在 Rust 侧（`util::absolutize`）：所有来自后端的相对路径统一补成绝对地址，再交给 UI。
这条规则只写一次，本地库阅读、站点阅读、离线下载都走它。

## 5.3 阅读页的三个开关

| 开关 | 管什么 | 代价 |
| --- | --- | --- |
| 译注 | 是否把译文叠到图上 | 只看已有缓存时零成本 |
| 预翻译 | 打开这一集就**让后端开译**（不等你开译注） | 每页一次识图，后端排队跑 |
| 下载到库 | 让**后端**把这一集存进它的本地库 | 一集 ~100 张 × 120KB ≈ 12MB，占的是服务器的盘；下完阅读直接读 `/files/` |
| 在库 n/m | 这一集在库里，但只有 n 页落在磁盘上（其余在网盘） | 点一下「下载到库」就整集落地；不点也能读，只是每页要等后端去网盘取 |

「预翻译」与「译注」是两件事：前者让后端干活，后者只决定要不要画到图上。
显示条件是 **两者的或**：开着预翻译就一定把译文画出来 —— 用户开它的目的就是
「先译好我再看」，还要再点一次「译注」才显示等于白点。

「预翻译」在 App 里**默认开**（配置 rev 2 起）：打开一话就该看到中文，而不是先看到
「点一下让后端翻译」。老版本存下来的 `preTranslate:false` 会在读配置时迁移成 true；
已经是 rev 2 的配置不动 —— 用户自己关掉的，不能被迁移又打开。

设置页除了本地那几项，还有一节「后端识图与翻译」，读写的其实是后端面板的
`config/settings.json`：识图开关/模型、每窗张数、取图并发、每窗审校（联网查证、回写术语表、
强度、模型）、文本翻译来源与模型、magpie 网关。面板那一页剩下的 WebDAV、限速、worker 数
手机上不摆 —— 那些属于折腾后端的人。

那颗 chip 现在说的是「下载到库 / 已在库」：落到后端，不落到手机。
进度来自后端任务（`download.job`），chip 上实时显示「下载中 42/126」，不是干等两分钟。

页面的「能不能算完成」看后端给的 `settled`（已译 或 确认空白），不看 `processed`
（有缓存）。只看后者的话，只剩韩文没中文的页会被当成已完成，
遮罩撤掉、屏幕上却一个字都没有。

### 遮罩：一页有五种状态，不是一层黑

和面板同一套判定顺序（`paintMasks`），所以两边看起来是一个东西：

| 状态 | 什么时候 | 长什么样 |
| --- | --- | --- |
| 加载中 | 这一页的图还没到（`img != ok`） | 暗底 + 流动微光 + 顶部浮标「图片加载中…」，页高至少 320dp |
| 加载失败 | `img` 报错 | 暗红 + 浮标「图片加载失败」，页高收到 140dp |
| 校准中 | 这一窗识完了、审校还没回 | 蓝光遮到判定回来，不露未校准的字 |
| 识别中 | 正在识图 / 补漏 | **不压暗**，只在右上角挂「识别中 · 8/24」 |
| 无译文 | 有图、处理过、但一个中文都没有 | 45° 轻斜纹 + 右上角「本页无译文」，画面照样能读 |

要点是「还没轮到这一页」什么都不盖 —— 之前一律铺半透明黑，读者看到的是整屏灰块，
而且分不清是在加载图、在识图、还是这页本来就没字。

### 气泡浮层：点一下看韩文

中文贴在原气泡的位置（坐标来自后端，按显示宽度等比缩放），白底 + 细边 + 半粗体，
和面板的 `.ocr-box` 一致；点一下那块变成韩文原文（浅黄底），再点回中文。
异常巨大的框（高度超过页高 25%）直接不贴，避免一次误合并盖住半张画。

气泡被顶出屏幕是宽度算法的问题，不是排版玄学：中文比韩文长一截，
框宽原来只夹到「原气泡宽 × 1.9」，靠右的气泡一长就比右边剩下的空间还宽，字自然跑到屏幕外。
现在先算屏幕能放下多少（`screenW - 2 * edge`），再把框宽夹在这个上限之内；
右边放不下就把整块往左挪，贴左边缘时退到 4dp 留白。竖直方向同理：中文往下长会压到下一张图，
按「字数 × 字号 / 框宽」估行数，估出来的高度（不低于原气泡高）超出这一页就整体上移。

## 5.4 详情页：分页 + 逐集下载

详情页原来有两个硬伤，都是「看着像功能，其实没接上」：

| 症状 | 根因 |
| --- | --- |
| 点「下一页」页码不前进 | 后端 `/api/title/:id` 把 `page` 写死成 1，压根没读查询串 —— 页码只是前端自己的状态 |
| 详情页没有下载 | 只有进阅读页才能下载，想批量存一话得一个个点进去再退出来 |

修完之后：

- 后端按 `?page=` 拉对应页，并把**服务器实际返回的页码**回给前端（上游会把越界页码夹到最后一页，
  直接回请求值会让「下一页」永远点不灰）；作品元信息缓存 120 秒，翻页只换单集列表，不重抓作品页；
- 前端翻页保留旧列表，只在动作行转小圈，不再整屏闪白；翻完回到顶部，分页控件在列表上下各一份；
- 每行一个下载胶囊：下载到库 / 排队 / 下载中 42/126 / 已在库 / 重试；顶部一颗「下载到库 N 集」；
- **付费集不排队**：上游对这些集根本没有原图，排进去只会立刻报「没有可下载的图片」，
  所以它们在行内直接标「付费」且不可点；后端万一跳过了，行内也会写「后端跳过：付费或无访问权限」；
- 已在库的集点进去**直接读后端磁盘**（`/files/`）：不用再去站点现拉，也不走图片代理。

状态在 ViewModel 里是一张 `Map<集号, DlState>`：`inLibrary` 是磁盘事实（来自 `library.check`），
`running/saved/total` 是后端任务的实时进度。点一串集只会攒一个后端任务 ——
后端一个任务能下多集，比每集单开省掉一次「抓整份单集列表」，也避免两个任务同时写同一份 `manifest.json`。

## 5.5 本地库：逐话补译

本地库的单集列表原来只能看「译 97/127」这串数字，想译得先进阅读页点「译注」再退出来。
现在每行一颗胶囊，点一下就地开始补译：

| 胶囊文案 | 含义 |
| --- | --- |
| 翻译 | 这一话后端一页中文都没有 |
| 译 97/127 | 有部分中文，点了接着译 |
| 翻译中 104/126 | 后端在跑，右边是「已出中文页数 / 总页数」 |
| 排队 | 后端全局一次只跑一个补译任务；后面的排着，胶囊上带位次（`排队 2/5`） |
| 已译完 | 没活可干了 |
| 重试 | 上一次失败了（读不到图 / 后端超时） |

判「完成」看后端的 settled（已译 + 确认没字的页），不看 translated：
一话里常有几页纯图，104/126 + 22 页空白才是真的完成，拿「有中文的页数 = 总页数」判断会永远差几页。
本地扫盘给不出 settled，所以进列表时会问一次每话状态（一话一个 GET，连着三次拿不到就停手）。

进度轮询在 ViewModel 里：Map<集号, EpTrState>，3 秒问一次。点几话就**一次**全部交给后端
（`translate.start` 带全集号），后端把同作品的多次点击并成一条任务，前端只负责报状态：

- `running` → 「翻译中 104/126」
- `queued` → 「排队 2/5」（后端全局串行，位次来自 `queuePosition`）
- `done` → 「已译完」（判据是 settled：已译 + 确认没字的页）
- `idle` → 只剩「后端取不到这一话的图」这类真异常，连着三次读不到就停手

以前是前端自己串行、被拒就隔 15 秒重踢一次 —— 后端一忙就成了两边打架，界面上满屏「重试」。
现在「踢一脚」这件事没了：排队是后端的职责，前端报状态就够了。
顶部有「不再等（N话）」—— 只停前端轮询，后端任务照跑。

## 5.6 下载的落点是后端的本地库

以前 App 的「下载」是把图拉到手机（`episode.download`）。问题不是慢，是**两套账**：
手机上有一份、后端库里没有，本地库列表看不到它，换台手机还得再下一遍，
而面板那边的下载又是另一回事。

现在的链路是一条：

```
App 下载 → POST /api/download {titleId, episodes, keepLocal:true}
        → 后端把原图写进 output/<titleId>_<标题>/episodes/  (库里可见)
        → App 轮询 /api/jobs/:id 刷「下载中 42/126」
        → 收工后 /api/library/check 报「已入库」，点这一集直接读 /files/
```

`keepLocal` 是关键：后端存储如果配成 WebDAV，默认**只上传、不落本地**。
面板那种任务下出来的集，图在网盘上——App 读得出来（`/files/` 会去网盘取），
只是第一遍每页都要等一次网盘往返（实测 250ms ~ 1.2s，之后是磁盘命中 ~50ms）。
App 发起的任务一律要求保留本地副本，所以「下载到库」下来的集是直接读磁盘的。

后端那边只加了一个请求字段和一个只读接口：`/api/library/check` 扫 `episodes/` 目录，
按集号回「几张图、多少字节」。和 `/api/library` 是同一份磁盘事实，不另存状态。

## 6. 已知边界

- App 除「下载」外是**只读客户端**：翻译、OCR、术语表维护都在后端。
  下载是后端任务（`/api/download`），App 只负责发起、看进度、下完刷新列表。
- 没有登录/多用户：默认整台后端只有一份数据，和面板共用。
- 阅读页是竖向长条（webtoon 本来的排版），没有做分页阅读器。
- 主题跟随系统或手选，不做动态取色。
