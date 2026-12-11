# DSH Remote · Wear OS 客户端

![可爱肥鱼](new-icon.png)

手表上远程操控电脑里的 **DeepSeekRuntime**（DSH）。给 Android 9 / Wear OS 2 的圆表做的一套独立客户端：连上你的电脑、看会话、读输出流、批审批、回答问题、换模型。

- 包名 `com.kuinone.dsh.wear`，`minSdk 28`（Android 9 / Wear OS 2）、`targetSdk 34`、`compileSdk 36`
- 按 **400×400 圆屏**设计：所有列表用 `ScalingLazyColumn`，内容随弧线收拢（「圆屏列表缩放」，可在设置里关掉变成等高直列表）
- 界面为 **Material 3 Expressive**（`MotionScheme.expressive()`），右滑退出走 Wear 的缩放转场
- 协议 100% 自己实现（Noise IK 握手 + 分片 + RPC + 事件归并），**已用官方测试向量逐字节验证**

![聊天页](docs/screenshots/05-chat.png)

---

## 1. 这是什么，和手机版差在哪

手机版 `ds-harness-remote` 是 Expo 跨平台应用，功能面很宽。手表屏只有 400×400 像素，所以这份客户端**重做**了信息密度与交互，而不是把手机界面缩小。

| 能力 | 手机版 | 手表版 |
| --- | --- | --- |
| 配对登录 | ✓ | ✓ `dsh-pairing-v1`：主入口是「输入配对链接」（电脑出二维码，把 `v1.` 后口令填到手表）；带摄像头的表款多一个扫码入口 |
| 邮箱 + 密码 + 2FA 登录 | ✓ | ✓ |
| 会话列表 / 新建 / 重命名 / fork | ✓ | ✓ |
| 聊天：历史分页、流式、思考、工具卡、失败原因 | ✓ | ✓ |
| 审批（允许一次 / 不允许） | ✓ | ✓ 左滑快速拒绝 |
| 提问（选项 / 多选 / 自定义 / 倒计时） | ✓ | ✓ |
| 模型与执行权限切换 | ✓ | ✓ |
| `/compact` 与任意斜杠命令 | ✓ | ✓ 独立命令页 |
| 语音输入 | ✓ | ✓ 系统听写 |
| 微光（always-on） | ✓ | ✓ 可只显示时钟 |
| 交互式终端（PTY） | ✓ | ✗ 400px 屏上不可用，改用命令页 |
| OAuth 浏览器登录 | ✓ | ✗ 手表浏览器体验太差，走配对链接/密码 |
| WebRTC / 局域网直连 | ✓ | ✗ 只走中继 |
| 文件上传、图片预览、Office 渲染 | ✓ | ✗ 屏幕与输入都不适合 |
| Bot 模式、ACP 第三方后端 | ✓ | ✗ 面向桌面的配置型功能 |

## 2. 功能清单

**连接与配对**
- 输入配对链接（电脑二维码下方的链接，或只填 `v1.` 后那串 43 字符口令）——手表不假装自己能扫码，扫码只在带摄像头的表款上出现；随后显示 8 位校验码，等待电脑确认后自动落库
- 邮箱 + 密码登录，服务器要求二次验证时切 6 位验证码
- 设备列表选择要连的电脑，记录主机公钥指纹（配对后指纹变化即拒绝连接）
- 断线重连、失败原因分类（网络 / 凭据失效 / 被拒绝 / 版本不支持）

**会话与聊天**
- 会话列表：标题、目录、运行中状态；新建、重命名、fork、压缩；**默认隐藏子 agent / 侧边会话**（可在「行为」里打开），Host 从未命名的空壳会话也不再出现
- 聊天：上滑翻历史、点按展开思考与工具输出、流式输出自动跟随、失败原因内联显示
- **Markdown 渲染**：标题、列表、引用、代码块（等宽 + 背景）、**GFM 表格**（≤3 列画网格、更宽改成卡片）、行内粗体/斜体/代码/删除线/链接，可在「行为」里关掉
- **用量条**：当前上下文 token 数、缓存命中率、累计 prompt/输出（`上下文 60.6k · 命中 80% · ↑61.5k ↓2.1k`）
- 工具行可逐条展开原始参数与结果；**朗读**最后一条回答（系统 TTS）、一键「继续」
- 发送方式可选「排队」或「插话」（steer），运行中可停止
- 审批卡：工具名 + 原因 + 允许/拒绝；提问卡：芯片选项 + 自定义输入 + 剩余秒数

**扩展**
- **工作区文件浏览器**：逐级浏览电脑上的工程目录，点开文本文件只读查看，可继续向后读
- **连接日志**：最近的连接/断开/失败原因与传输诊断，出问题时不用再猜
- **后台提醒**：AI 跑完一个任务时向手表发通知（前台服务 + 心跳保活 + JobScheduler 兜底 + 开机自启），可在设置里开关、限定「仅后台时提醒」、调整空闲轮询间隔

**设置（全部持久化，进程被杀也保留）**
| 分组 | 项目 |
| --- | --- |
| 界面 | 主题（跟随系统/深/浅）、强调色 6 档、字号 4 档、行距 3 档、圆角 3 档、**圆屏列表缩放**、动效（表达性/标准）、时间显示、滚动条、行图标、语言 |
| 聊天 | 气泡样式 4 种、时间戳、思考、工具调用、工具输出、上下文行、紧凑流式、发送方式、快捷短语（可编辑，默认 3 条）、每页条数 10–100 |
| 行为 | 触感强度 4 档、流开始提示、审批提示、微光模式、微光时隐藏内容、运行时常亮、Markdown 渲染、用量条、子 agent 会话、任务完成提醒、仅后台提醒、后台保持连接、空闲轮询 1–30 分钟、忽略电池优化 |
| 连接 | 服务器地址、自动重连、连接提示、默认权限、恢复上次会话 |
| 关于 | 版本、设备名、密钥前缀、传输诊断、预览模式、恢复默认 |

| 圆屏列表缩放开 / 关 | |
| --- | --- |
| ![fan on/off](docs/screenshots/18-fan-compare.png) | 同一页同一滚动位置：左侧条目随弧线收拢并缩小，右侧全部等高满宽 |
| 界面 | 说明 |
| --- | --- |
| ![欢迎](docs/screenshots/01-welcome.png) | ![配对](docs/screenshots/13-manual-pairing.png) |
| 首次连接：输入配对链接 / 邮箱登录 / 改服务器 | 输入配对链接；支持粘贴整条链接或只填 `v1.` 后的口令 |
| ![首页](docs/screenshots/03-home.png) | ![会话](docs/screenshots/04-sessions.png) |
| 首页状态卡与快捷入口 | 会话列表（标题 / 目录 / 运行中） |
| ![模型](docs/screenshots/07-models.png) | ![命令](docs/screenshots/08-commands.png) |
| 模型与执行权限 | 斜杠命令页 |
| ![设置](docs/screenshots/10-settings.png) | ![外观](docs/screenshots/11-appearance.png) |
| 设置四分组 | 外观：主题 / 强调色 / 字号 / 行距 / 圆角 |
| ![聊天（Markdown + 用量）](docs/screenshots/23-chat-usage.png) | ![Markdown 表格](docs/screenshots/24-markdown-table.png) |
| 顶部用量条：上下文 / 缓存命中 / ↑prompt ↓输出 | GFM 表格：等宽列 + 分隔线，列对齐取自分隔行 |
| ![模型列表](docs/screenshots/21-models.png) | ![会话工具](docs/screenshots/22-tools.png) |
| 模型列表（Host 的 id/name/models 结构） | 会话工具：工作区文件 / 分支会话 / 重命名 / 连接日志 |
| ![行为](docs/screenshots/13-behaviour.png) | ![关于](docs/screenshots/12-about.png) |
| 行为：发送方式 / 触感 / 微光 | 关于：版本、密钥、传输诊断 |

## 3. 构建

需要 JDK 21 与 Android SDK（platform 36、build-tools 36）。

```bash
export ANDROID_SDK_ROOT=/d/android-sdk          # 或 Windows 路径
./gradlew :protocol:test                        # 协议层测试（66 个用例）
./gradlew :app:assembleDebug                    # 调试包
./gradlew :app:assembleRelease                  # R8 混淆包（约 3.1 MB）
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
```

### 签名

Release 包已用仓库内的密钥签名（`keystore/dsh-wear-release.jks`，别名 `dsh-wear`，4096 位 RSA，有效期 30 年，口令在 `keystore.properties`）。构建脚本检测到 `keystore.properties` 就自动签名，删掉这两个文件则回落到未签名产物。

```bash
./gradlew :app:assembleRelease        # -> app/build/outputs/apk/release/app-release.apk
$ANDROID_SDK_ROOT/build-tools/36.0.0/apksigner.bat verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

证书指纹（SHA-256）：`f3b1208a898b2ea928558ebed4bad66777167d7f156e01caeef5743c8f393655`

这套密钥随工程一起放在本地，**没有提交到任何远端**；如果以后要上应用商店或改由你自己的密钥签名，换掉 `keystore.properties` 指向的 jks 即可，注意包名不变时换签会导致覆盖安装失败。

wrapper 已随仓库提交（Gradle 8.14.4）。首次运行 `./gradlew` 会自行下载 Gradle 发行包。

版本矩阵：AGP 8.13.2 / Kotlin 2.2.20 / Gradle 8.14.4 / JDK 21。
`androidx.wear.compose` 固定在 **1.6.2**：1.7.x 的 `aar-metadata` 要求 `compileSdk 37` 与 AGP 9.1，与当前工具链不兼容。

### 在模拟器上看界面（没有电脑可连时）

```bash
adb shell am start -n com.kuinone.dsh.wear/.MainActivity \
  --ez dsh_preview true -e dsh_route "chat/demo-1"
```

`dsh_preview` 打开示例数据，`dsh_route` 直接跳到某一页（`chat/demo-1`、`commands/demo-1`、`models/demo-1`、`input/demo-1`、`settings`、`appearance`、`about`……）。截图脚本：`bash scripts/shot.sh .shots/x.png`。

### 版本号约定

`versionName` 形如 `1.0.3-20261205`（语义版本 + 打包日期），`versionCode` 每次发版 +1。改代码后重新出包时请同时递增这两项：`app/build.gradle.kts` 顶部。

## 4. 架构

```
protocol/           纯 JVM，无 Android 依赖，可单独测试
  Codec.kt          base64url / hex / SHA-256 / HMAC / HKDF
  X25519.kt         RFC 7748 标量乘（BigInteger 实现，兼容 API 28）
  ChaChaPoly.kt     ChaCha20-Poly1305 封装 + 计数器 nonce
  NoiseIk.kt        Noise_IK_25519_ChaChaPoly_SHA256 握手与传输密钥
  FragmentCodec.kt  48 KiB 分片与重组（DSHF 头）
  WireJson.kt       线格式 JSON（重复键校验）
  RpcChannel.kt     {v,id,type,timestamp,payload} 信封 + 请求/响应配对
  HarnessGateway.kt harness.remote.call / stream.open 网关与流订阅
  RelayFrames.kt    控制帧与 relay 帧
  ChatReducer.kt    事件流 → 消息行/审批/提问（与手机版 event-reducer 同语义）
  PairingProof.kt   配对证明（HKDF + HMAC）

app/
  data/      Settings（持久化设置）、IdentityStore（身份+凭据，Keystore 加密）、
             RemoteApi（REST）、DshClient（连接与状态编排）、SecretBox（AES/GCM）
  service/   RelayTransport（WebSocket + 握手 + 分片收发）
  ui/        AppNav（SwipeDismissableNavHost）、Components（M3E 基础件）、
             Haptics、M3Icons（52 个 Material Symbols）、theme/、screens/
```

数据流：`RelayTransport` 收字节 → `FragmentCodec` 重组 → `RpcChannel` 拆信封 → `HarnessGateway` 分发 → `ChatReducer` 归并成消息行 → Compose 渲染。上行对称：会话动作 → `RpcChannel.call` → 加密 → `relay` 帧。

## 5. 安全

- 传输：Noise_IK 单向认证握手（手表为发起方），握手完成后的每条消息独立 ChaCha20-Poly1305 加密，prologue 绑定 `connectionId` 与双方设备 ID，防重放到别的连接。
- 信任：配对时记录主机 X25519 公钥指纹，之后指纹不匹配**拒绝连接**（不静默继续）。
- 本地：X25519 私钥与两个 token 用 **AndroidKeyStore 的 AES/GCM** 加密后落盘（`enc:v1:` 前缀）；密钥库不可用时退化为明文并标注 `raw:v1:`，不会凭空丢配对。
- 传输加密：ChaCha20-Poly1305 为**纯 Kotlin 实现**（`protocol/.../ChaCha20Poly1305.kt`），不依赖设备 JCE provider —— 部分 Wear OS 2 机型没有 `ChaCha20-Poly1305` 算法，会抛 `no provider found for chacha20-poly1305`。代价是 Poly1305 用 `BigInteger` 实现，48 KiB 分片约 30–60 ms、4 MiB 上限消息在低端表上可能到秒级；协议栈里的大消息很少见。
- 配对证明：`HKDF(X25519(手表私钥, 服务器公钥), salt=sessionId)` 派生证明密钥，对 `POST\npath\nSHA256(body)` 做 HMAC，与服务器共享的 `scanSecret` 分离。

## 6. 验证情况（请连同局限一起读）

已做：
- `:protocol:test` **66 个用例全绿**，其中 Noise 握手的 message1/message2 与 4 条 transport 密文与官方 `fixtures/crypto/v1/noise-ik.json` **逐字节一致**；RFC 8439 AEAD 向量（§2.8.2 加密、附录 A.5 解密后逐字节回加密）、配对证明向量同样通过。
- Gradle `assembleDebug` / `assembleRelease`（R8）均可出包，release 1.2.0 为 3.64 MB。
- Wear OS 2（API 28，400×400 圆屏）模拟器上逐屏截图核对，见 `docs/screenshots/`。
- Release 包（R8 混淆 + 资源压缩）已安装并在模拟器上跑通聊天页（`19-release-chat.png`），说明序列化、图标、主题在混淆后都正常。
- 实测：右滑可见缩放退出转场；改主题后 `force-stop` 重启仍保留（持久化有效）；身份密钥落盘为 `enc:v1:` 密文。

1.1.0 修正的具体问题（用户真机反馈）：
- 会话列表混入子 agent 会话与无标题空壳会话 → 列表按 `parentSessionId` / `origin` 过滤，未命名会话用目录名兜底；
- 连接「过一会自己断但界面仍显示已连接」→ 服务端 `ping` 已回 `pong`，新增心跳看门狗（默认 25s 心跳，超过 3 倍静默即判定失效）、90 秒存活探测、以及 5s→60s 退避的自动重连，断开原因会写进状态卡与连接日志；
- 模型列表空 → Host 的 `session/modelCatalog` 分组字段是 `{id, name, models}`，此前误按 `{provider}` 解析；
- 按钮文字偏上 → 统一 `ButtonLabel`（`includeFontPadding=false`、行高≈字号），审批/提问/主按钮全部套用。

未做（重要）：
- **没有连接真实电脑端到端跑过**：本机没有可用的 DSH Host 与账号，登录、配对、聊天流、审批回路都只做到了「协议层与服务器契约一致 + 界面可走查」。
- 未在真实 Wear OS 2 硬件上试（只有模拟器）；相机扫码路径在无摄像头设备上会自动隐藏。
- 微光模式按 API 实现（`AmbientLifecycleObserver` + 全黑调色板），但模拟器无法真实熄屏，未验证功耗与烧屏表现。
- 界面文案只有中文，`strings.xml` 未做完整 i18n 抽取。

## 7. 目录

```
app/             Android 模块（Compose / Wear）
protocol/        协议与归并逻辑（纯 Kotlin，含测试）
docs/            wire-spec.md、api-rest.md、截图
scripts/shot.sh  模拟器截图辅助
new-icon.png     应用图标源图（透明背景；由它生成 mipmap-*/ic_launcher*.png）
ds-harness-remote/  上游参考源码（只读，未修改）
```

## 8. 1.2.0 变更

- **回合折叠**：一轮结束后，工具调用与思考过程收进「已完成 · 52 秒 · 3 次工具调用」这一行，点一下展开；最终报告始终可见。下方给出完成时间、↑提示/↓输出 token、缓存命中率，以及从工具参数里推导出的「产物」卡片（点开就是工作区文件）。
- **进行中计时**：正在跑的回合显示「思考中 · 38 秒」，每秒刷新。
- **底部数据面板**：上下文、提示、输出、缓存读/写、命中率、速度（tok/s）六行完整显示，不再省略号截断。
- **模型下拉**：聊天页底部「模型」一行打开选择面板，列出 provider · 推理档位，选中即下发 `session/selectModel`。
- **会话按工作区分组**：同一目录的会话归到一组，标题显示目录名与条数；长按会话可重命名、分叉、归档/取消归档、置顶/取消置顶、打开工作区文件。归档项默认隐藏，可一键切换。
- **不再截断**：全站移除 `maxLines + Ellipsis`，长文本自然换行；超长内容用「展开全文 / 收起」折叠。
- **图标补齐到 110 个** Material Symbols（圆角变体），列表行、按钮、统计卡统一带图标。
- **输入**：Enter 只换行，发送由按钮负责；语音输入与语音朗读已移除。
- **后台保活**：新增 `KeepAlive`（`AlarmManager.setExactAndAllowWhileIdle`，随「空闲轮询」分钟数调度）+ 前台服务 + 持久 JobScheduler 作业三重保障；设置页「后台保活」显示电池白名单状态。**Wear OS 2 装不了 Shizuku**（它只有手机版），所以走的是系统允许范围内最接近「一步到位」的组合。
- **工作区文件**：`workspaceFiles/list` 会依次尝试 `workspaceFileScopeId`/`sessionId`/`workspaceFileScope` 三种参数形状，并把服务器原始错误完整显示出来，便于定位版本差异。

仍然存在的限制：删除会话在工作区协议里没有对应 RPC（只能归档）；上下文占用按 token 绝对值显示，因为 Host 不下发模型窗口大小。

## 9. 1.3.0 变更（2026-12-05）

- **会话按工作区分组**：组标题显示文件夹名（不是完整路径），点标题折叠/展开；组头的 `＋` 在该工作区里新建会话，`⋮` 打开工作区操作（新建会话、重命名工作区、删除工作区）。会话行不再显示路径，只显示预设名。
- **草稿会话**：点 `＋` 先进入「新会话」页，发出第一条消息时才真正在电脑上创建会话，不再留下空会话。
- **单行数据条**：聊天页底部原先的六行卡片压缩成一行图标条（上下文 / 提示 / 输出 / 缓存命中 / 速度），放不下时横向滚动。
- **重命名预填**：重命名页现在带出原会话名（之前因为路由参数丢失而为空）。
- **文件浏览修复**：列表重复 key 导致的崩溃已修（`Key "README.md" was already used`），路径改由内存传参，空路径不再发起读取请求。
- **启动不再 ANR**：提醒服务改为退到后台（主线程空闲）时启动，冷启动首帧不再被 `startForegroundService` 超时打断。
- 版本号 `1.3.0-20261205`（versionCode 10），签名 APK 3,691,812 字节。

### 发布到 HiWear

资源页：<https://bbs.hiwear.net/resources/3414>。发新版是「发布更新」表单（`/resources/3414/post-update`）：先把 APK 传到 `/attachments/upload?type=resource_version&context[resource_id]=3414&hash=<version_attachment_hash>`（`XF-Ajax: 1`，带 `_xfToken`），再提交 `new_version=1`、`version_string`、`version_type=local` 与该 hash，成功后 302 到 `/resources/3414/updates`。

## 10. 1.4.0 变更（2026-12-06）

- **会话是 3 页的横向翻页器**：会话 / 审阅 / 工具。左划进入审阅，再左划是工具与命令。审阅页用 `workspace.git.status` 列出本轮改动的文件（`M/A/D/R/C/U` 字形 + `+n −n`，二进制标 `bin`），点文件进只读查看器。
- **回合计时修正**：耗时与完成时间改为按事件自带的时间戳计算，并按 `data.turn` 分组；此前所有回合共用一个 `Turn(-1)`，所以完成时间都是最后一个回合的、耗时恒为 0 秒。
- **产物识别**：工具参数按 JSON 递归取值（`path/file/target/uri…`），不再只认 `"path"` 字面量；回合尾部出现「产物 N」卡片。
- **行高全局收紧**：`tightTypography()` 把每档字号的行高设为 `fontSize × 1.12` 并居中裁剪，按钮不再偏高、标签垂直居中；主按钮 52→40dp。
- **高对比度**：设置 → 界面 → 高对比度，提亮前景与描边。
- **访问权限**：聊天页底栏模型旁显示当前权限档位，点开可切换「先询问 / 工作区内修改 / 完全权限」。
- **模型下拉显示当前模型**：优先本轮选择，其次上次选择，再次主机默认。
- **工作区折叠状态**挂在 Application 上，进出会话不再复位；**空会话**（无标题、无活动、超过 10 分钟）默认隐藏，设置里可打开。
- **工作区文件浏览修复**：`workspaceFiles/*` 的参数之前被包成 `args.args.*`，服务端报 `arg fields do not match the descriptor`；现在扁平传递。
- 版本号 `1.4.0-20261206`（versionCode 11），签名 APK 3,757,124 字节。

## 11. 1.5.0 变更（2026-12-06）

- **按钮与条目文字居中，这次从排版根上修**：`TextStyle.tight()` 额外设 `includeFontPadding = false` 与 `lineHeight = fontSize`（`LineHeightStyle.Trim.None`），CJK 字形在等宽行盒里不再被顶到上沿；卡片再按内容的 intrinsic 高度收紧（Wear `Card` 默认带最小高度、内容顶对齐，短行因此看着"偏高"），行内文字另加 1dp 光学补偿。实测 400×400：卡片文字 ink 中心与卡片中心差 **−0.5px**（修前 −2.5px），主按钮标签偏移 **0.0px**。
- **高对比度入口提到设置首页**（原来只埋在「界面」页里，用户找不到）：设置第一行 「高对比度 开/关」。
- **会话页右滑能退出了**：`HorizontalPager` 会吞水平手势，导航图收不到返回滑动；页 0 上现在自己识别右滑（>90dp 且水平占优）并 `popBackStack()`，页 1/2 上仍由 pager 翻页。
- **审阅页不再报 `The RPC parameters are invalid.`**：`workspace.git.status` 不在 Host 的远程白名单里（`ds-harness-remote/packages/plugin/src/harness-remote-bridge.ts` 的 `HARNESS_REMOTE_ALLOWLIST`），改走流式 `workspaceFiles/changes`；git status 仅作回退，两者都失败时才并排显示两条原因。
- **模型与权限显示真实值**：模型取 `session/list` 投影里的 `modelSelection`（`next` → `lastUsed` → 自身），权限档位取 `permissionPresets/catalog` 下发的目录；目录为空时明确写「这台电脑的会话没有上报可切换的权限档位」，不再拿写死的三档冒充。
- **文件查看器**：新增扩展名分派（Markdown 默认渲染并可一键切源码；图片给出说明；目录列表按文件家族配图标），无扩展名但含标题/围栏代码的文件也会按 Markdown 渲染；「继续读取」改为累加而不是覆盖。
- **审阅设置不再跳「行为」页**：那行从审阅页移除。
- 版本号 `1.5.0-20261206`（versionCode 12），签名 APK 3,775,508 字节；已发布到 HiWear。

发布脚本：`python scripts/publish.py 1.5.0-20261206`（登录 → 读编辑页拿 `attachment_hash` → 传 APK 到 `/attachments/upload?type=resource_version` → 提交 `post-update`，302 到 `/updates` 即成功；站点是 UTF-8，别再按 GBK 解码）。

## 12. 1.6.0 变更

- **权限档位**：读 Host 投影 `permissions.currentValue`（上游是 `{options, currentValue}` 对象，之前按字符串读导致恒显示 read-only）。
- **置顶 / 归档**：请求形状改为 `{request:{sessionId}}`，成功后本地集合就地更新，失败写连接日志。
- **草稿**：输入框按会话保存（400ms 防抖），含「新建会话」那条草稿，重启仍在。
- **回合计时**：上方的计时删除，回合尾部显示蓝色「已深度思考 N 分 N 秒」，运行中每秒刷新。
- **工作区标题**：主题色实心胶囊 + 白字，会话行左右内缩，层级清晰。
- **高对比度**：移到「界面」页，效果为控件 1dp 白边。
- **开关**：改用自绘动画开关（spring 滑块），不再用「开/关」文字。
- **刷新不跳底**：仅当视口本就在底部时跟随流式输出。
- **会话四页**：左滑依次为 对话 / 上下文详情 / 工作区文件 / 命令；审阅页移除。
- **上下文详情**：150dp 环形图（首开从 0 扫出）+ 已用/峰值/提示/输出/命中率/推理 token 明细。Host 不下发窗口大小，满量程取本会话峰值。
- **文件查看**：代码文件带行号与轻量高亮；Markdown 默认渲染；图片按 `workspaceFiles/readBytes` 预览；「保存到手表」写入应用专属目录。
- **文件链接**：回答里出现的源码路径显示为 chip，点击直接进工作区查看器。
- **高版本 Android**：补 `FOREGROUND_SERVICE_DATA_SYNC` 与 `POST_NOTIFICATIONS`（API 34 起缺前者会在启动前台服务时抛 SecurityException），首次启动申请通知权限，并禁止在后台启动前台服务（API 31+）。

## 13. 1.6.1 变更

- **导出登录凭据**：设置 → 「导出登录凭据」会把服务器地址、主机标识、设备标识、访问/刷新令牌打成 JSON 放进剪贴板，屏幕同时显示全文。用于把已配对会话交给测试环境，或迁移到另一台机器。
- 页面明确标注「含访问令牌，只给自己或指定的人用」，且只在内存与剪贴板中停留，不落盘、不写日志。
