# AdSkip 服务端 API 参考（API）

基础地址：`https://<服务器域名>:3210`。云端同步客户端仅接受 HTTPS，并要求配置规则签名密钥和 SHA-256 证书 pin。

服务端非 loopback 监听必须同时配置 `TLS_CERT` 与 `TLS_KEY`。本地开发可绑定 `127.0.0.1` 并使用 HTTP；TLS 由反向代理终止时，服务端也应只绑定 loopback，避免将明文端口暴露到网络。

## 通用约定

- **请求体**：所有带请求体的端点必须显式声明 `Content-Type: application/json`，否则返回 `415`（阻断跨站表单伪造）
- **请求体上限**：1 MiB（`MAX_BODY`）。超限在协议层被拒绝——keep-alive 连接返回 `413`，冷连接可能直接断开 socket；超限正文不会整体进入应用内存
- **JSON 限制**：通用端点键数 ≤ 100；规则发布 ≤ `MAX_APPS × 8 + 20`，批量上报 ≤ `MAX_BATCH_EVENTS × 8 + 20`。嵌套深度均 ≤ 5，1 MiB 正文上限仍有效，越界返回 `400` 或 `413`
- **鉴权**：管理端点需要 `Authorization: Bearer <ADMIN_TOKEN>`；未配置 `ADMIN_TOKEN` 时管理端点返回 `503`；令牌比较为常数时间实现
- **限流**（内存令牌桶，空闲桶 5 分钟回收）：读 120 次/分/IP、写 10 次/分/IP、v1 上报同时受 IP 与 deviceId 两个桶限制（各 30 次/分）；超限 `429`；批量上报在读体之前先做 IP 级预检
- **CORS**：配置 `CORS_ORIGINS` 白名单时，命中回显 Origin、不命中不发送该头；未配置时不允许跨域。允许 `If-Match` 请求头，暴露 `ETag` 与 `X-Rules-Signature` 响应头
- **错误格式**：`{"error": "<信息>"}`
- **状态码**：`400` 载荷非法 / `401` 未鉴权 / `404` 不存在 / `412` 发布前置条件冲突 / `413` 请求体超限 / `415` 类型错误 / `429` 限流 / `500` 内部或写盘错误 / `503` 未配置令牌、健康降级或去重容量耗尽

## v1 协议（当前）

### GET /api/v1/rules/latest

下发规则包。带 `If-None-Match: <hash>` 命中时返回 `304`（零正文，省流量）。

```json
{
  "schemaVersion": 2, "version": 3, "hash": "sha256:...", "updatedAt": "...",
  "rules": { "globalKeywords": ["跳过"], "globalViewIds": ["skip"], "globalSelectors": ["[desc*=\"跳过\"] [click=\"true\"]"], "apps": {}, "disabled": [] }
}
```

`selectors` 为**纯增量字段**（schema 2 引入）：`MIN_SCHEMA_VERSION` 保持 1，不识别的旧客户端会照常加载并忽略它。客户端对每条选择器做一次编译，编译失败的条目静默丢弃（见下方「选择器校验的两端分工」）。

响应头：`ETag: <hash>`

### PUT /api/v1/rules  `[admin]`

发布规则包（旧包自动备份轮转，保留 5 份）。

可选 `If-Match: <当前 hash>`（与当前接口返回的 hash 原样比较）；不匹配返回 `412`，不会写盘或递增版本。`*` 表示允许覆盖当前规则。不带该头的旧管理端保持原行为。管理后台在加载规则时保存 hash，发布携带该值；冲突时保留草稿并提示重新加载比较。v0 发布接口同样支持，v0 规则读取与发布响应新增 `hash`。

```json
{ "keywords": ["跳过"], "viewIds": ["skip"], "selectors": ["[vid$=\":id/skip_view\"]"], "packages": { "com.x": { "keywords": ["..."], "viewIds": ["..."], "selectors": ["..."], "disabled": false, "gestureFallback": false } } }
```

校验：包名须匹配 `^[a-zA-Z][\w]*(\.[a-zA-Z][\w]*)+$`、关键词 ≤12 字、总条目 ≤2000、应用数 ≤2000。响应 `{"ok":true,"version":N,"hash":"sha256:..."}`

`packages.*.gestureFallback` 为**纯增量字段**（默认 `false`，仅接受布尔）：包级手势放权。广告 SDK 自绘触摸树（如优酷 xadsdk）整棵无 `clickable` 节点，客户端「可点击路径」护栏必然拒绝、坐标兜底不执行。开启后客户端仅放行该包「无可点击路径」的引擎已确认目标（以目标自身 bounds 为手势落点），黑名单/合法性/敏感系统界面护栏语义不变。旧客户端不识别此字段并忽略之。

另有一条**无需字段**的放行路径：引擎命中通道为 `selector`（选择器逐条人工编写、快照驱动、可审计）时，客户端同样放行「无可点击路径」的坐标手势兜底——微博开屏跳过按钮整条祖先链 `clickable=false` 即此形态（#216）；文本/ViewID 通道命中维持原契约不放行。上报事件的 `channel` 字段透传真实命中通道（`text|viewId|selector`）。

### 选择器校验的两端分工

| 环节 | 服务端（`isValidSelector`） | 客户端（`SelectorParser`） |
| --- | --- | --- |
| 长度 | 整条 ≤ `MAX_SELECTOR_LEN = 256` | 整条 ≤256、单个 value ≤64 |
| 字符 | 白名单 `[\p{L}\p{N}_\s.^$+*>\[\]"'=:\/-]`（放行 Unicode 字母数字，否则中文关键词场景会被整条丢弃） | 不做字符白名单，只认文法 token |
| 结构 | 引号个数、方括号个数配平（快检，不校验顺序） | 完整文法：key ∈ `text/desc/vid/click`、运算符 ∈ `= * ^ $`、组合符、最多 4 段 compound |
| 不过时 | 丢弃该条 | 丢弃该条（静默） |

**服务端是必要不充分的快检，语法权威在客户端。** 两端判定相同的向量固化在 `server/test/fixtures/selectors.contract.json`，由 `server/test/selectors.contract.test.ts`（服务端一侧）与 `client/app/src/test/java/com/qingqi/adskip/engine/SelectorContractTest.kt`（客户端一侧）共同消费；有意判定不同的向量记在夹具的 `divergences` 段并写明原因，防止「有意的差异」被后续改动悄悄抹平。

### POST /api/v1/rules/test  `[admin]`

规则模拟器——与客户端 `RulesRepository.ruleSetFor(pkg)` 同源：全局 + 应用专属关键词/ViewID/选择器合并匹配，禁用开关置 `hit=false`。载荷必须是 JSON 对象，`null`/数组/标量按 `400` 拒绝。

```json
// 请求 { "pkg": "com.x", "text": "跳过广告", "viewId": "com.x:id/skip" }
// 响应 { "hits": [{"match":"keyword","keyword":"跳过","field":"text"}], "hit": true, "disabled": false, "selectorNotes": [] }
```

选择器通道是**近似判定**：服务端没有节点树，凡是需要上下文关系的表达式（组合符）、或依赖 `desc` / `click` 属性的规则，服务端判不了，会原样列入 `selectorNotes`（`{rule, reason}`）而不是伪装成「未命中」。只有单个 compound、只用 `text`/`vid` 且样本齐备时才会给出 `match: "selector"` 命中；比较语义与客户端 `SelectorMatcher` 对齐（trim + 小写，`=` 全等 / `*` 包含 / `^` 前缀 / `$` 后缀，`text` 样本超 64 字符直接不匹配）。

### POST /api/v1/reports/batch

批量补报（读体前先按 IP 预检限流）。`deviceId` 由客户端首次运行时生成并持久化，至少 8 个字符；`ts` 使用 Unix 毫秒时间戳。

```json
{ "deviceId": "≥8字符", "epoch": "可选安装期标识（8-64位 [A-Za-z0-9_-]）", "events": [ { "seq": 1, "eventId": "可选稳定事件ID", "pkg": "com.x", "label": "应用友好名（可选，缺失回退 pkg）", "channel": "text|viewId|selector", "ts": 123 } ] }
```

每个事件可带可选 `label`（应用友好名，≤256 字符）；缺失或为空时服务端回退 `pkg`，保证旧客户端不传 label 也能在统计页显示包名。最多 50 条，非法事件被静默跳过；全部无效返回 `400`。

**事件时间归属**：`ts` 为事件发生时刻（Unix 毫秒）。服务端按 `STATS_TZ`（IANA 时区，默认 `Asia/Shanghai`）把 `ts` 钳制到「最近 7 天内」后归入对应日期分片——23:59 发生、次日 00:01 到达的事件计入前一天；`ts` 缺失、为 0 或超出窗口的事件回退为服务端接收时间。`STATS_EVENT_TIME=off` 可关闭该行为（全部按接收时间归档）。

**幂等（epoch + seq）**：客户端离线队列为每个事件分配 `epoch` 内单调递增的 `seq`；`epoch` 为安装期随机标识，重装后 seq 从 1 重来但 epoch 变化。服务端按 `(deviceId, epoch)` 维护 seq 高水位：`seq ≤ 高水位` 判重复丢弃，`seq > 高水位` 接受并推进；seq 空洞（丢失的序号）不阻塞后续事件。仅当批次带 `epoch` 且全部事件带 `seq` 时启用；旧客户端不带这两个字段时退回逐次计数。高水位为进程内存态（24h TTL、5 万键上限），重启后首批可能重复计数——与 `eventId` 去重叠加使用可进一步收窄窗口。

`eventId` 若提供，须匹配 `^[A-Za-z0-9_.:-]{1,128}$`，同一事件重试必须复用。去重键为 `(deviceId, eventId)` 的 SHA-256，和计数一同持久化，重启后仍有效；保留窗口随统计分片清理（默认 90 天），每日最多保存 20000 个新 ID，达到容量后拒绝整批并返回 `503`。未提供 ID 的旧客户端及 v0 上报保持逐次计数，不能保证重试去重。

响应 `{"ok":true,"accepted":N,"duplicates":D,"gaps":G}`，`accepted` 只含本次新增事件，`duplicates` 含 seq 高水位判重与 eventId 判重之和，`gaps` 为 seq 空洞数（仅幂等启用时非零）。成功响应前写入对应日期分片（临时文件写入、文件 fsync、rename），写入失败返回 `500` 并回滚本批内存计数和 ID；重试可以重新提交。该保证针对进程异常退出，不承诺断电场景的目录元数据持久化。v0 成功响应也在写盘后返回。

### GET /api/v1/stats/summary

默认公开读取；`STATS_READ_AUTH=1` 时需要管理令牌。

```json
{ "total": 0, "today": 0, "byDay": [{"day":"2026-08-30","count":0}], "byApp": [{"pkg":"com.x","label":"X","count":0}], "recent": [] }
```

`byDay` 最近 14 天；`recent` 跨天取最近 50 条（服务端缓存汇总，上报后自动失效）。

### GET /api/v1/health

正常返回 `200` 与 `{"status":"ok","timestamp":"..."}`；已观察到的统计写盘失败返回 `503` 与 `status:"degraded"`，后续写入或重试成功后恢复。该接口反映已知故障，不会主动探测磁盘或预先保证可写。

### GET /api/v1/admin/logs  `[admin]`

内存访问日志环形缓冲（最近 200 条，含方法/路径/状态码/IP/耗时）：

```json
{ "entries": [ { "ts": "...", "method": "GET", "path": "/api/v1/rules/latest", "status": 200, "ip": "192.168.1.5", "ms": 1 } ] }
```

## 协议演进

| `schemaVersion` | 状态 | 变更 |
| --- | --- | --- |
| `1` | 历史 | v1 载荷（`globalKeywords` / `globalViewIds` / `apps` / `disabled`） |
| `2` | **当前** | 新增 `selectors` 字段（`rules.globalSelectors` + `apps.*.selectors`）；`MIN_SCHEMA_VERSION` 保持 1 |

兼容约定：服务端按 `MIN` 校验、客户端按 `schemaVersion` 决定是否解析新字段；选择器是纯增量字段，旧客户端照常加载并忽略，停发即回退 schema 1 行为。存量 `rules.json` 的 `schemaVersion` 低于当前值时由兼容层单向补齐（`hash` 的计算输入含 `schemaVersion`，客户端会因此多同步一次，属预期）。v0 平铺形状（只有 `keywords`/`viewIds`/`selectors`/`packages`，无 `rules` 体）的存量文件在加载时由平铺 `packages` 提升为 `rules.apps`，并按应用级 `disabled` 标记重建 `rules.disabled`，迁移后形状与发布路径产出完全一致。语法、校验上限与契约夹具见 [DESIGN-PHASE1-SELECTOR.md](../planning/DESIGN-PHASE1-SELECTOR.md)（步骤 C）。

## v0 兼容协议（旧客户端，形状不变）

| 路由 | 说明 |
| --- | --- |
| `GET /api/rules/latest` | 旧形状规则包（无 hash/ETag）；平铺字段含 `selectors`，管理后台按此形状编辑 |
| `PUT /api/rules` `[admin]` | 发布（与 v1 同一校验管线） |
| `POST /api/skip` | 单条上报——已与 v1 同源校验：包名须符合 PKG_RE（非法 `400`）、支持 channel 字段 |
| `GET /api/stats/summary` | 同 v1 响应 |

## 静态资源

| 路由 | 说明 |
| --- | --- |
| `GET /` | 产品落地页（服务端把 `{{APP_VERSION}}` 占位符替换为 `server/package.json` 的版本号，避免文案与发布版本漂移） |
| `GET /admin` | 管理后台（登录 + diff 预览 + 规则模拟器 + 统计看板） |
| `GET /download` | 下载 APK（`APK_FILE`，默认仓库根 `AdSkip-latest.apk`） |

`/download` 找不到 APK 时返回 `404`。可通过 `APK_FILE` 环境变量指定绝对路径或相对服务端工作目录的文件路径。
