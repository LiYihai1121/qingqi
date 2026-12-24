# 变更日志

本文件记录面向用户和运维的版本变更。版本号遵循 Semantic Versioning，正式版本标签以 Git 中的 `vX.Y.Z` 为准。

版本与提交的完整对应关系见 [发布历史与提交链路](docs/planning/RELEASE-HISTORY.md)。

## 目录

- [Unreleased](#unreleased)
- [1.3.0](#130---2026-10-30)
- [1.2.0](#120---2026-10-29)
- [1.1.0](#110---2026-10-19)
- [1.0.1](#101---2026-10-16)
- [1.0.0](#100---2026-10-13)

## [Unreleased]

上报可靠性 P0（`DESIGN-SERVER-MOBILE-READINESS` §5.1 A1/A2/A4）：服务端支持事件时间归属与 `epoch + seq` 幂等，客户端跳过上报改为离线队列优先。协议向后兼容——旧客户端不带 `epoch`/`seq` 时服务端退回逐次计数；`versionCode` 待发布时递增。

### Added (Unreleased)

- **事件时间归属**：服务端接受客户端 `ts` 并按 `STATS_TZ`（默认 `Asia/Shanghai`）钳制到最近 7 天归入对应日期分片，跨天到达的事件计入发生日；`STATS_EVENT_TIME=off` 可回退为按接收时间归档。
- **上报幂等 `epoch + seq`**：`POST /api/v1/reports/batch` 支持可选 `epoch`（安装期标识）与事件 `seq`（epoch 内单调），服务端按 `(deviceId, epoch)` 高水位判重，响应新增 `gaps` 字段；`REPORT_IDEMPOTENCY=off` 可关闭。
- **客户端离线上报队列**：跳过事件先持久化（容量 500、保留 7 天）再发送，失败按状态码分类——2xx 与永久失败（400/401/403/413/415/422）出队，408/429/5xx/网络异常保留队首；触发点为入队即试、12h Job、网络恢复回调。

### Fixed (Unreleased)

- **微博开屏广告无法跳过（Issue #216）**：真机快照（D1 / Mi 9）实证根因——微博开屏的「跳过」控件是 `clickable=false` 且**整条祖先链都不可点击**的 TextView（触摸由广告 SDK 的 `OnTouchListener` 处理），引擎文本通道虽能命中，但 `SafetyGuard` 的「可点击路径校验」会将其拦截，点击永不执行。修复：`SkipRuleEngine.findTarget` 返回命中通道；护栏对**选择器通道**命中的目标（逐条人工编写、快照驱动、可审计）允许无点击路径时走坐标手势兜底，且跳过上报透传真实命中通道（`text|viewId|selector`）；文本 / ViewID 通道维持原契约不放行。服务端种子升级为 v1 形状（legacy `packages` 条目本会被兼容层静默丢弃）并新增 `com.sina.weibo` 专属选择器规则（`[text="跳过"]` / `[desc="跳过"]` 精确匹配，控制误触面）。规则经云同步下发后生效。
- **`PORT` 配置校验**：非法值（非整数或越界）启动即报错，不再静默回退 3210。
- **上报不再回退 v0**：v1 批量失败时事件留在队列重试，消除「网络抖动导致同一事件双份入库」的窗口。
- **规则缓存并发安全与手势负坐标防护**：`RulesRepository` 的 `LinkedHashMap(accessOrder = true)` 读写与失效统一持锁；`SkipAdService.dispatchNodeGesture` 对中心坐标做非负钳制；服务端停机与启动回滚时释放 `reportsApi` 幂等水位定时器并移除 `rulesApi` 残留重复实例。

## [1.3.0] - 2026-10-30

开屏适配与后端可靠性版本：新增爱奇艺、优酷开屏跳过的专用适配（含包级手势放权 `gestureFallback`），服务端改为按实例隔离配置与缓存并补齐可靠性契约测试。协议向后兼容——新增字段默认关闭，旧客户端无需升级；`versionCode` 自 `20` 递增至 `21`。

### Added (1.3.0)

- **爱奇艺开屏跳过**：针对 17.10.5 的混淆结构新增专用窄匹配（包名 + 混淆 ID `unused_res_a` + 「关闭」文案 + 右上角小型可点击容器 + 广告层引导文案）；命中后改派触摸手势，因为该按钮的 `ACTION_CLICK` 会假报成功却不关闭。任一条件变化即保守不匹配。
- **包级手势放权 `gestureFallback`（默认 `false`）**：开启后允许对「引擎已确认、但整棵树无可点击路径」的目标按自身 bounds 派发手势，用于优酷这类触摸由 SDK 自处理、不向无障碍暴露可点击路径的开屏。黑名单、敏感系统界面等护栏语义不变。
- **debug 变体规则种子接收器**（仅 debug，不进 release）：无签名密钥时可用 `adb` 注入与云端同源的规则载荷，便于真机验证。

### Fixed (1.3.0)

- **后端可靠性**：默认回环监听；服务配置、存储缓存、限流与访问日志按实例隔离；修复过期统计缓存未淘汰和跨日汇总缓存；后台写盘失败保留增量并重试，健康接口报告已知写盘故障；停机等待在途请求并刷新数据。
- **规则发布与上报**：规则发布键数预算支持 2000 应用；管理后台携带 `If-Match`，冲突返回 412 并保留草稿；事件上报成功前持久化，新增可选设备级事件 ID 去重与 `selector` 通道。旧客户端无需升级，但无 ID 事件仍不能去重。JSON 存储继续限定单实例写入。

## [1.2.0] - 2026-10-29

权限清单补全与功能收敛版本：权限清单新增通知项、整体下线快捷设置磁贴、界面主色回归薄荷绿；同时完成客户端五层包结构重组与协作/文档归一化。无协议或数据形态变更，`versionCode` 自 `19` 递增至 `20`。

### Added (1.2.0)

- **「服务设置」补充通知权限项**：权限清单新增「通知（服务守护提醒）」一项，读 `NotificationManager.areNotificationsEnabled()` 的系统真值，按「就绪 / 需要处理 / 无法自动确认」三态呈现。此前清单只声明了 `POST_NOTIFICATIONS` 却没有任何入口能查它，用户授权与否无从得知——而 Android 13+ 未授权时「服务守护」的通知会被系统**静默丢弃**，表现为「跳过莫名失效」。「去设置」在未授权时先弹系统运行时授权弹窗，已授权则直达本应用通知设置页。
- **行为分析平台的设计与开发计划（文档）**：新增 `DESIGN-TELEMETRY-ANALYTICS.md`（目标 / 埋点事件 / 指标口径 / 数据模型 / ADR / 风险）与 `PLAN-TELEMETRY-ANALYTICS.md`（WBS / 排期 / 测试 / CI / 部署 / 分工），并登记到文档地图。本期仅立项，未含代码实现。

### Removed (1.2.0)

- **删除快捷设置磁贴（Quick Settings Tile）**：整体下线该功能，包括 `device/SkipTileService.kt`、`device/QuickTileLogic.kt`、磁贴图标、`AndroidManifest.xml` 中的 `TileService` 注册与 `BIND_QUICK_SETTINGS_TILE` 权限、权限清单中的「快捷设置磁贴」项，以及相关文案、单测与文档引用。理由是磁贴的「是否已添加」系统无公开查询 API，在权限清单里只能停在「无法自动确认」；而它提供的「点一下开关」与首页状态盾牌卡重复。**影响**：已在快捷设置中添加过磁贴的用户，升级后该磁贴失效（需从系统快捷设置中移除残留项）。

### Changed (1.2.0)

- **界面主色回归薄荷绿**：品牌色由 v4 科技蓝（`#3D7DF6`）切回与落地页一致的薄荷绿（主色 `#1D7C43` / 标识色 `#57E08E`）。同步更新 `Color.kt` 品牌阶梯与中性色（转绿调）、深色方案、快捷瓦片（品牌绿 / 琥珀 / 紫）、启动器图标背景渐变（`#57E08E → #2FA968`）与窗口导航栏色（`#176336`）。无协议或数据形态变更。
- **落地页版本号写死为 `1.1.0`**：`server/public/index.html` 不再输出 `{{APP_VERSION}}` 占位符文本。
- **落地页路线图对齐重置后版本序列**：时间线由重置前的 `v1.0 / v2.x / v3.0 / v3.1+` 改为真实的 `v1.0.0 / v1.0.1 / v1.1.0 / v1.2`，内容与 `CHANGELOG` 三段记录一致；当前版本节点加品牌绿光晕强调。
- **依赖与工具链维护**：OkHttp `5.5.0 → 5.5.1`、activity-compose `1.9.3 → 1.13.0`、lifecycle `2.8.7 → 2.11.0`（均为当前稳定版；AGP 9.5.0 / Kotlin 2.5.0-Beta 等预发布版未采用）。`ktlintCheck` / `assembleDebug` / `testDebugUnitTest` 全绿，Compose 版本仍由 BOM 统一约束。`bun run typecheck` 改由 `bun x tsc` 调用，修复 Bun 1.4.x 生成的 `.bin/tsc` 垫片无法定位包根导致的门禁假红。
- **规划文档版本序列分区**：`ROADMAP.md` 新增「重置后版本序列」小节，历史代际章节归入「重置前历史代际（归档，不再更新）」；`ROADMAP-ADS.md` 里程碑表中未交付项的发布编号改为「待定」，历史草案编号降为追溯线索。两份文档不再混读 `1.x` 与 `3.x`。
- **客户端包结构按五层重组**：源码由「按技术分层 + 顶层散落」整理为 `core/`（common·events·locale·storage）、`domain/engine/`（纯 Kotlin）、`data/{local,remote,repository,sync,model}/`、`platform/{accessibility,device}/`、`presentation/{navigation,designsystem,feature,common}/`、`di/`（组合根）。跨包依赖方向由 `ArchitectureBoundaryTest` 机器强制，包移动不改变任何运行时行为与协议。
- **导航与主题驱动呈现统一**：底部导航目的地与路由收敛为单一事实源，页面配色改为全部走主题令牌（禁止硬编码色值），由 `UiContractTest` / `ColorSchemeContractTest` 守护。
- **协作规范与文档归一化**：新增 `DEV-PROJECT-GUIDE.md` 与 `DESIGN-TECH-SOLUTION.md` 两份团队入口并互相声明分工与冲突裁决；`AGENT-WORKFLOW.md` 补充「认领板按 `git worktree list` 重建」「结构类测试必须 `--rerun-tasks --no-build-cache` 否则拿到假绿」「他人已 `git add` 时改用独立 worktree 提交」三条实证条款；引入 `markdownlint-cli2` 文档门禁（CI job `Docs Lint`）与根 `.markdownlint-cli2.jsonc` 规则集。

### Fixed (1.2.0)

- **点击防护加固与异步计数保持**：`SafetyGuard` 补充高频事件下的重复点击拦截用例；统计计数在异步落盘未完成时不再被后续读取清零（此前快速连续跳过可能少计）。无协议变更。

## [1.1.0] - 2026-10-19

面向用户的界面重构与质量整改版本：v4 蓝色视觉方案落地并重建六页与导航，UI 评审 P0/P1/P2 全量整改，新增 archify 架构图技能。无协议或数据形态变更，`versionCode` 自 `18` 递增至 `19`。

发布：annotated tag [`v1.1.0`](https://github.com/LiYihai1121/qingqi/releases/tag/v1.1.0) 指向合并后的 `main`（`6d8e622`，PR #196 squash 合入）。制品 `AdSkip-v1.1.0.apk`（2,288,495 bytes），SHA-256 `86bb8c374acb174d022349431562a5c10537785841f9f630e72b0f9145f40634`，Release 同时附 `SHA256SUMS`。

### Added (1.1.0)

- **archify 架构图技能**（`skills/archify/`）：把架构 / 流程 / 时序 / 数据流 / 状态机五种图型渲染为带明暗主题切换与 PNG/JPEG/WebP/SVG 导出的独立 HTML，供仓库文档与设计评审出图；MIT 许可，随包携带 `LICENSE` 与 `NOTICE.md`。
- **v4 界面结构补齐**：新增引导页与规则页，底部导航扩展为六页（首页 / 应用 / 规则 / 日志 / 设置 / 我的）。

### Changed (1.1.0)

- **v4 蓝色视觉方案**：按设计稿重建六个页面与导航，统一品牌蓝、间距、圆角与排版令牌，替换早期薄荷绿配色。
- **品牌统一「轻启」**：项目与应用的品牌名称由「净启动 AdSkip」统一为「轻启」——Android 客户端桌面名 / 无障碍服务名 / 快捷磁贴名、README 标题、服务端落地页与管理后台、架构文档与路线图标题等用户可见位置全部同步。包名（`applicationId`）、`Theme.AdSkip`、APK 产物名（`AdSkip-vX.Y.Z.apk` / `AdSkip-latest.apk`）等内部标识刻意不变，覆盖升级兼容性与分发链路不受影响。
- **仓库更名 `qingqi`**：GitHub 仓库由 `LiYihai1121/ui-app` 更名为 `LiYihai1121/qingqi`，README、文档链接与 App 内项目/反馈入口同步；历史记录中的旧名与备份目录名按事实保留。

### Fixed (1.1.0)

- **UI 评审 P0**：启动器图标背景与窗口导航栏色切换为 v4 科技蓝，消除 `Color.kt` 与资源侧两处品牌色事实源；移除「用户123456」假用户名与「Premium 会员」假徽章，改为「本地用户 / 数据仅保存在本机」中性文案。
- **UI 评审 P1**：日志空态迁移到通用 `EmptyState`；语言单选映射收敛到 `LanguageLabels` 单一实现；底部导航「规则」补实心双态图标；系统关键词标签改用专用色；设置页 URL / 密钥 / 证书指纹输入接入即时校验；引导页移除误导性页码点。
- **UI 评审 P2**：清理死代码与无引用资源；`LabeledSwitch` 标题补两行省略策略；首页占位符抽入字符串资源。

## [1.0.1] - 2026-10-16

针对 v1.0.0 上线后实测到的两处跳过链路缺陷的修复版。无新增能力，无破坏性变更，`versionCode` 自 `17` 递增至 `18`。

发布：annotated tag [`v1.0.1`](https://github.com/LiYihai1121/qingqi/releases/tag/v1.0.1) 指向合并后的 `main`（`c68133a`，PR #167 squash 合入）。制品 `AdSkip-v1.0.1.apk`（2,226,747 bytes），SHA-256 `ea6cd1222cee432795831781e3c3fd36af632025d10299f33b9a0b26f822976e`，Release 同时附 `SHA256SUMS`。

### Fixed (1.0.1)

- **模拟开屏广告自测在发布版永远点不动**：安全护栏对「本应用自身包名」一律拒绝点击（防自触发死循环），而自测浮层恰好就在本应用内，其「跳过」按钮因此永远点不了——自检只会走到超时。现改为**仅自测态**由调用方显式放行自身包，默认拦截行为不变，且放行不削弱支付类应用、敏感系统界面等其它底线。
- **跳过次数被重复累加**：单次跳过首页先显示 2、约 5 秒后变 3，而跳过记录恒为 1；且每轮落盘都会把同一批增量再算一次，计数随使用时间无界膨胀。现计数收敛为单一写入路径（日志写入不再顺带计数），落盘后立即清空待落盘增量。

### 验证 (1.0.1)

- `cd client && ./gradlew ktlintCheck assembleDebug testDebugUnitTest` 全绿；新增 `StatsRepositoryTest`（7 例）与扩充后的 `SafetyGuardTest`（21 例）通过。
- Structure Contract（`com.qingqi.adskip.arch.*`）全过；`release.yml` 运行 `38866018994` completed success，产出并校验 `AdSkip-v1.0.1.apk` 与 `SHA256SUMS`。

## [1.0.0] - 2026-10-13

仓库重置（`推倒重来`）后的首个正式版本，SemVer 自 `1.0.0` 起重新计数。重置前的产品历史（`v2.0.0`–`v3.4.2`，含 tag、GitHub Release 与已发布制品）完整保留在备份 `.git-backup-20261013-224952` 与远端 `LiYihai1121/ui-app` 旧仓，新仓不继承旧版本号、不移动旧 tag。

本版本承载 AdSkip 全部既有功能（Android 无障碍跳过客户端 + Bun/TypeScript 服务端：规则中心、统计 API、管理后台、落地页），并落地重置前已合入但未随版发布的两项加固（旧仓「未发布」批次）。

### Added (1.0.0)

- **v1 批量上报事件 `label` 字段**：服务端 `cleanReportEvent` 接受可选 `label`（向后兼容，旧客户端不发送不影响）；客户端 v1 事件补 `event.put("label", label)`。API 文档同步更新。
- **上报通道证书锁定**：`reportSkip` 的 `httpPost` 改用 `clientForPins`（`CertificatePinner`），与规则同步通道一致。指纹经设置页下发，未配置 pins 时 fail-closed 同步拒发（不降级明文通道）。

### Changed (1.0.0)

- 版本号：`versionCode` 自 `16` 递增至 `17`（Play Store 单调递增约束，git 历史重置不回退），`versionName` 为 `1.0`；服务端 `server/package.json` 为 `1.0.0`，二者 major.minor 一致。
- 安全模型新增「传输层锁定」行（`CertificatePinner` 覆盖 v0/v1 全路径 + fail-closed）。

### 验证

- `cd server && bun run typecheck` + `bun test`（97 用例）全绿。
- `cd client && ./gradlew ktlintCheck assembleDebug testDebugUnitTest` 全绿；`assembleDebug` 产出 `app-debug.apk`（约 14 MB）。
- Structure Contract（`com.qingqi.adskip.arch.*`：目录白名单 / 包边界 / Manifest 契约 / 仓库卫生）全过，确认重置后守护仍成立。
