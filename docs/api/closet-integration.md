# 鱼搭管理集成

此模块将本管理平台适配为鱼搭 `/api/manage/v1` 的 HMAC 客户端。开关默认为关闭；关闭时控制器、权限/菜单种子、RestClient 与运行检查均不注册。

上游契约与接入说明由鱼搭仓库（`smart-closet-server`）维护：`docs/reference/management-api.yaml`（OpenAPI 契约）、`docs/reference/management-api.md`（签名、示例与错误排查）、`docs/operations/deployment-topology.md`（部署拓扑与密钥配对）。本仓库 `docs/integrations/closet/management-api.yaml` 是契约源的逐字快照（头部 4 行记录来源提交与 sha256），请勿手改：鱼搭契约变化后运行 `scripts/sync-closet-contract.sh [鱼搭仓库路径]` 同步，`--check` 只比对。`ClosetContractSnapshotTest` 随 `mvn verify` 运行：校验快照未被手改、本服务调用的上游操作都在快照里；能读到契约源（同级 `../smart-closet-server` 或 `CLOSET_CONTRACT_SOURCE`）时逐字节比对，CI 读不到私有鱼搭仓库时跳过这一项。新增上游调用须登记到该测试的 `USED` 列表。

## 启用

在 start 的环境中配置：

```dotenv
APP_CLOSET_ENABLED=true
APP_CLOSET_BASE_URL=http://127.0.0.1:8080
APP_CLOSET_KEY_ID=primary
APP_CLOSET_SECRET=<至少 32 个 UTF-8 字节>
APP_CLOSET_CONNECT_TIMEOUT=2s
APP_CLOSET_READ_TIMEOUT=90s
APP_CLOSET_SLOW_READ_TIMEOUT=5m
```

使用独立的高熵密钥，并通过秘密管理器把匹配的 key ID 与 secret 配置到鱼搭管理接口。`.env.example` 只给出空值示例。开关开启后，启动会拒绝非 HTTP/HTTPS URL、无主机 URL、空 key ID、短 secret 或非正超时。Ready 日志输出脱敏后的鱼搭 URL，不输出 secret。

鱼搭管理接口应只绑定回环地址或内部网络，并限制来源为 start。HMAC 验证调用方身份与请求完整性，不替代网络隔离。Compose 的默认 URL 使用 `host.docker.internal`；跨主机部署时必须设置为可从 start 容器访问的内网地址。

## start 路由与权限

所有路由均需要 start 的 Bearer Access Token。

| start 路由 | 权限 | 行为 |
| --- | --- | --- |
| `GET /api/v1/closet/users`、`GET /{username}` | `closet:user:read` | 列表、详情；start 的 `page` 从 0 起，转发时加 1，响应转换为 `PageResponse`。 |
| `POST /api/v1/closet/users`、`PATCH /{username}/status`、`PATCH /{username}/role` | `closet:user:write` | 创建用户、启停、改角色。 |
| `POST /api/v1/closet/users/{username}/password-reset` | `closet:user:reset-password` | 重置密码。创建用户与重置密码的 `password` 可省略（生成临时密码），填写时与鱼搭一致：至少 12 个字符、UTF-8 编码后不超过 72 字节，在 start 侧先校验并返回鱼搭同款提示。 |
| `GET /{username}/sessions`、`GET /{username}/portable-links`、`GET /{username}/quota` | `closet:user:read` | 查询用户会话、便携链接和额度。 |
| `DELETE /{username}/sessions`、`DELETE /{username}/portable-links/{linkId}` | `closet:user:write` | 强制下线、吊销便携链接。 |
| `PUT /{username}/quota` | `closet:quota:write` | 设置额度；`null` 表示恢复默认，数值范围 0–1000。 |
| `GET /api/v1/closet/insights/{overview,wardrobe,usage,trends}` | `closet:insights:read` | 仅转发明确列出的洞察路由与各路由允许的查询参数；趋势 `metric` 可重复。 |

SUPER_ADMIN 在集成启用时获得全部 `closet:*` 权限（种子见 `ClosetPermissionBootstrap`）。导航包含“鱼搭业务”目录及衣柜洞察、业务用户、注册与邀请、账号审计、安全审计、运行监控、数据导出、模板审核、风格词审核等页面；业务大屏作为平台首页，不再有独立菜单（启动时会清理早期种入的 `closet-dashboard` 菜单）。关闭开关不会删除数据库里已种入的菜单，避免覆盖管理员调整；关闭后可在菜单管理中隐藏或删除该目录。

## 签名与追踪

start 使用 UTF-8 secret 计算 HMAC-SHA256，签名采用 base64url 无填充编码。规范串共九行、以 LF 连接且末尾没有换行：协议标识、方法大写、原始路径、规范化 query、Unix 毫秒时间戳、32 字符随机 nonce、操作人、start `traceId`、请求 body 的小写 SHA-256。query 按参数名和值排序，使用 RFC 3986 百分号编码。请求头为 `X-Closet-Key-Id`、`X-Closet-Timestamp`、`X-Closet-Nonce`、`X-Closet-Signature`、`X-Operator`、`X-Request-Id`。

`X-Operator` 来自已认证 JWT 的 `username` claim，`X-Request-Id` 来自当前 Trace ID。签名覆盖实际发送的 body 字节。密钥不写入审计、异常消息或启动日志。

## 错误映射

鱼搭 `401 MANAGEMENT_*` 映射为 `502 CLOSET_INTEGRATION_MISCONFIGURED`，不会伪装成平台管理员未登录。上游 5xx、连接错误和超时映射为 `503 CLOSET_SERVICE_UNAVAILABLE`。鱼搭校验错误保留 `VALIDATION_FAILED` 与字段 violations；用户/会话/便携链接/邀请码/模板缺失映射为 `404 NOT_FOUND`，重名或修改已撤销邀请码映射为 `409 CONFLICT`，最后一个启用 ADMIN 保护映射为 `409 CLOSET_LAST_ADMIN_PROTECTED`。

## 审计与运行检查

写请求逐项使用设计规定的 `CLOSET_*` action 审计成功/失败。metadata 只包含用户名、状态、角色或稳定错误码；请求密码、临时密码、邀请码明文不会写入审计。读取操作不产生写审计。

运行时服务依赖组件 `closet-service` 使用签名 GET `/api/manage/v1/users?size=1` 检查上游，探测超时为 2 秒。可在运行状态检查界面手动刷新。探测失败只显示通用原因，不包括密钥或完整配置。

## 限制

该适配不缓存洞察结果；超时不会自动重试，避免重复执行或制造不确定的远端行为。联调仍需鱼搭管理接口启用并配置相同 HMAC 凭据。


## 二期完整接入（2026-10-10）

二期接入时鱼搭 `feat/image-search` 已包含 `feat/management-ops-kpi`、全身穿搭、模型内存和图像检索能力。以 `../smart-closet-server/docs/reference/management-api.yaml` 与当前 Controller 为准，二期共 26 个 HTTP 操作；本适配全部支持，1.2 增量见下节。上游路径前缀 `/api/manage/v1` 对应本平台 `/api/v1/closet`，CSV 是同一操作的另一种格式。

| 新增路由（省略 `/api/v1/closet`） | 权限 | 页面及说明 |
| --- | --- | --- |
| `GET /insights/recommendations`、`GET /insights/ai` | `closet:insights:read` | 衣柜洞察中的推荐效果和 AI 用量，支持 username/from/to。 |
| `GET /ops/status` | `closet:ops:read` | 运行监控：健康问题、JVM/物理内存、磁盘、模型、索引、队列、服务商、会话。 |
| `GET /ops/tasks`、`GET /ops/operation-log` | `closet:ops:read` | 参数白名单；页码从 0 起，响应统一 `PageResponse`；status 可重复。无远程重试/取消/改配置入口。 |
| `GET /dashboard/snapshot` | `closet:dashboard:read` | 大屏汇总、24 小时/30 天趋势和分布，不接收 username 筛选。 |
| `GET /exports/daily?format=json` | `closet:exports:read` | 按天宽表封装在 `data` 中，支持 from/to。 |
| `GET /exports/daily?format=csv` | `closet:exports:read` | 保持认证，直接返回 UTF-8 CSV 与 Content-Disposition，不加 JSON 信封。 |
| `GET /exports/events` | `closet:exports:read` | cursor/since/limit/types，types 可重复，游标不改写。 |
| `GET /ops/mail` | `closet:ops:read` | 邮件模块开关、今日用量、近 days（1–30，默认 7）天分用途与状态计数、错误分类计数；不含收件人、地址、主题与正文。 |
| `GET /ops/monitor` | `closet:ops:read` | 监控规则状态、读数、阈值与最近检查时间；只读，不含告警地址。 |
| `GET /samples`、`GET /samples/stats`、`GET /samples/{id}`、`GET /samples/{id}/image` | `closet:samples:read` | 整套穿搭样本列表（status、limit 1–500）、统计、详情与原图（`no-store`，审核完成后原图已删除则 404）。 |
| `POST /samples`（multipart）、`PUT /samples/{id}`、`POST /samples/{id}/extract`、`POST /samples/{id}/review`、`POST /samples/{id}/template-draft`、`DELETE /samples/{id}` | `closet:samples:write` | 上传、编辑提取结果、模型提取、审核（APPROVED/REJECTED）、生成模板草稿、删除；上传按签名原始字节转发，审计只记动作、样本 id 与结果，不记图片和提取正文。 |
| `GET /templates` | `closet:templates:read` | 查看内置和样本模板。 |
| `PATCH /templates/{id}` | `closet:templates:write` | reviewStatus/enabled/bonus 三选至少一项，bonus 0–5，部分更新省略 null；成功/失败记录 `CLOSET_TEMPLATE_REVIEW`，鱼搭同步记录 TEMPLATE_REVIEW。 |

趋势新增 active_users、recommendations_shown、recommendation_likes/dislikes、wear_logs、model_calls/tokens、ootd_samples，粒度新增 month。

大屏与数仓出口保持鱼搭的隐私契约，只给汇总或 userKey；AI topUsers、任务所属用户仅在具备对应洞察/运维权限的管理页面展示。大屏不会复用这类明细接口。网关只允许已知路径和参数，不提供任意 URL 代理。

前端新增组件键为 `closet-ops`、`closet-exports`、`closet-templates`、`closet-samples`（整套样本，菜单“鱼搭业务”下，排序 52），和原有两个键一起注册到路由及菜单编辑器。大屏按 refreshAfterMs 刷新，最少 30 秒；页面隐藏/退出时暂停，读取失败后由管理员点击重试。模板审核查看与写入权限分离。

## 风格词审核（2026-10-31，鱼搭 #173）

助手从用户对话学到的风格词先只对本人生效，管理员批准后才进入鱼搭全站词表。本平台提供审核入口；鱼搭只返回人数，不返回用户名。上游路径 `/api/manage/v1/style-terms/pending*`。

| 路由（省略 `/api/v1/closet`） | 权限 | 说明 |
| --- | --- | --- |
| `GET /style-terms/pending` | `closet:styleterms:read` | `page`（0 起）、`size`（1–100）；按（词，映射）归并，字段 `term`、`styles`、`hits`、`proposers`、`legacy`、`firstProposedAtMs`、`lastProposedAtMs`、`sharedStyles`；响应另带 `vocabulary`（标准风格表）。 |
| `POST /style-terms/pending/approve` | `closet:styleterms:write` | `{term, proposedStyles, styles?}`；`styles` 修正映射（至多 2 个，须在标准风格内）。词立即对全站生效，替换已有映射。 |
| `POST /style-terms/pending/reject` | `closet:styleterms:write` | `{term, proposedStyles}`；驳回后对提出者本人也不再生效。 |
| `POST /style-terms/pending/batch` | `closet:styleterms:write` | `{action: APPROVE\|REJECT, items: [{term, proposedStyles}]}`，至多 50 项；逐项独立决定、独立审计，返回 `succeeded`、`failed`、`results[{term, ok, code}]`；批量批准沿用助手给出的映射，要改映射请单项批准。 |

审计动作 `CLOSET_STYLE_TERM_APPROVE`、`CLOSET_STYLE_TERM_REJECT`（成功与失败都记，详情含词与映射和错误码），鱼搭同步记 `STYLE_TERM_APPROVE`、`STYLE_TERM_REJECT`。菜单 `closet-style-terms`（组件键同名，权限 `closet:styleterms:read`）。上游 404 `STYLE_TERM_NOT_FOUND`（该词已被审核）转为平台 `NOT_FOUND`。

## 安全审计与助手 token 预算（2026-10-31，鱼搭 #181）

接入契约里此前未接的操作。安全审计明细含用户名，只在具备 `closet:security:read` 的管理页面展示，不进大屏与数仓出口；字段按契约原样透传，不增加字段。

| 路由（省略 `/api/v1/closet`） | 权限 | 说明 |
| --- | --- | --- |
| `GET /security-audit` | `closet:security:read` | 统一安全审计时间线。参数白名单 `from`、`to`（YYYY-MM-DD）、`username`、`category`（AUTH/ACCESS/ACCOUNT/INVITE/ASSISTANT/MANAGEMENT/MODEL）、`type`（`^[A-Za-z0-9_]{1,64}$`）、`page`（0 起）、`size`（1–100），不可重复。 |
| `GET /security-audit/integrity` | `closet:security:read` | 防篡改校验。上游会先封存已结束日再校验，因此本平台记录 `CLOSET_SECURITY_AUDIT_INTEGRITY_CHECKED`，元数据只含校验结论 `status`（失败时为错误码）。 |
| `GET /ops/assistant-token-budget` | `closet:ops:read` | 全站助手 token 今日用量与限额、账号默认限额；只读，限额来自鱼搭部署配置。 |
| `GET /users/{username}/token-budget` | `closet:user:read` | 单个账号今日 token 预算与用量。 |
| `PUT /users/{username}/token-budget` | `closet:quota:write` | 体 `{dailyTokenLimit}`，1–1000000000，`null` 恢复默认；总是带该键转发。审计 `CLOSET_USER_TOKEN_BUDGET_CHANGED`（用户名与新限额，恢复默认记 `DEFAULT`）。 |

新增权限 `closet:security:read`（授予 SUPER_ADMIN），菜单 `closet-security-audit`（安全审计，`/closet/security-audit`，组件键同名）。`GET /invites` 早已接入，本次只补登记到契约快照测试的已用操作清单。组件键白名单同时补上此前遗漏的 `closet-registration`、`closet-account-events`。

### 启动配置

鱼搭设置 `CLOSET_MANAGEMENT_ENABLED=true`、`CLOSET_MANAGEMENT_KEY_ID`、`CLOSET_MANAGEMENT_SECRET`（至少 32 UTF-8 字节）；管理后端设置 `APP_CLOSET_ENABLED=true`、`APP_CLOSET_BASE_URL`、`APP_CLOSET_KEY_ID`、`APP_CLOSET_SECRET`。两端 ID 和密钥必须一致。默认仍关闭，不在代码或前端写入真实密钥。

前端开发默认代理到 8081；非默认端口通过 `VITE_API_TARGET` 指向管理后端。浏览器来源需加入运行时配置 `security.cors.allowed-origins`；`APP_SECURITY_CORS_ALLOWED_ORIGINS` 只在新数据库初始化该值，已有数据库请在运行配置界面修改。

验证记录见 `docs/retrospectives/2026-10-10-closet-phase2.md`。

### 鱼搭内部管理页面的边界

鱼搭还存在使用本产品登录会话的 `/api/admin/ootd-samples` 的同名能力已由中立 `/samples`（1.11）接入，其余内部 API 如`/api/admin/processing/config`、任务取消及生图能力配置等内部 API。它们不在中立管理契约中，不通过本平台代理；二期完整接入指 1.1 契约中的全部 26 个操作。原图和私密媒体不开放给中立管理接口，运维接口只读。内置 `/api/admin/outfit-templates` 的审核行为已由中立 `/templates` 覆盖并共用存储。


## 1.2 完整账号控制（2026-10-20）

新增 13 个 HTTP 操作，连同 1.1 共支持 39 个操作。新增用户昵称、注册来源/注销筛选、单会话退出、登录锁定查看/解除、用户账号事件，以及注册模式、邀请码和全站账号审计。全部新路由、请求/响应、权限/菜单种子与审计 action 见 [1.2 代理契约](../integrations/closet/accounts-1.2.md)；完整路由权限目录见 [API 参考第 15 节](../API_REFERENCE.md#15-鱼搭管理集成可选)。

新增 `closet:registration:read/write` 授予 SUPER_ADMIN；菜单 `closet-registration`（注册与邀请）与 `closet-account-events`（账号审计）位于鱼搭业务目录。菜单组件键是前端接入约定，本次仅修改管理后端，未实现前端页面。

邀请码创建仅在当前响应透传一次性 `code`，成功审计只保存返回的 `id`；失败审计只保存目标 id 和稳定错误码，不保存请求/响应内容。邀请码 PATCH 只转发非 null 字段，空备注仍保留以清除原值；至少提供一个字段，有效期须在现在之后 90 天内，`maxUses` 不低于已用次数由上游判断。所有路径参数按单个路径段编码。

## 2026-11-05 全量同步与实时试穿

当前 69 个上游操作均有管理网关入口，新增实时试穿 22 个操作、6 个独立权限与 `closet-tryon` 菜单。完整路径、权限、完整替换、版本冲突、凭证保护、诊断及 SQL 字段归一化见 [管理接口覆盖清单](../closet-management-coverage.md)。配置仍沿用原 `APP_CLOSET_ENABLED`、HMAC 密钥与源服务地址，不需增加公网入口。


## 2026-11-11 收费与利润

当前91个上游操作均有网关入口，收费新增22操作与`closet:billing:read/write`权限。总开关、档位与成本、商品订单、兑换码、利润追溯及用户点数权益的路径、边界与验证见[收费接入清单](../integrations/closet/billing.md)。默认关闭与HMAC边界保持不变。

## 用户反馈（2026-11-23，鱼搭 #288）

鱼搭用户在“我的 → 意见反馈”提交的问题与建议，未登录也能提交（鱼搭侧做 CSRF、工作量证明与限流）。本平台只做查看与处理；上游路径 `/api/manage/v1/feedback*`，设计见鱼搭 `docs/design/2026-11-23-用户反馈：匿名提交与后台处理设计.md`。

| 路由（省略 `/api/v1/closet`） | 权限 | 说明 |
| --- | --- | --- |
| `GET /feedback` | `closet:feedback:read` | `page`（0 起）、`size`（1–100），筛选 `status`、`category`、`submitter`、`q`、`from`、`to`（空值忽略，其他参数 400）；响应另带 `counts`（四种状态的数量，不受 status 筛选影响）。只有 `submitter=ACCOUNT` 返回 `username` 与 `userKey` |
| `PATCH /feedback/{id}` | `closet:feedback:write` | `{revision, status?, reply?, note?}`，回复与备注最多 1000 字、空串清空；只有附带账号的反馈能回复，鱼搭会给用户发站内通知 |
| `DELETE /feedback/{id}` | `closet:feedback:write` | 物理删除 |
| `GET /feedback/settings`、`PUT /feedback/settings` | read / write | 是否允许未登录提交，PUT `{anonymousEnabled, revision}` |

审计动作 `CLOSET_FEEDBACK_UPDATE`（详情只有改了哪些字段与新状态）、`CLOSET_FEEDBACK_DELETE`、`CLOSET_FEEDBACK_SETTINGS`，不记正文、回复、备注与联系方式；鱼搭同步记 `FEEDBACK_EDIT`、`FEEDBACK_DELETE`、`FEEDBACK_SETTINGS`。菜单 `closet-feedback`（组件键同名，权限 `closet:feedback:read`）。上游 `FEEDBACK_*` 错误：404 转 `NOT_FOUND`，409（版本冲突、不能回复）转 `CONFLICT` 并带鱼搭的中文说明，其余 4xx 转 `INVALID_PARAMETER`。

## 公告管理（2026-12-17，鱼搭 #321）

给鱼搭用户发公告：投放位置、受众、测试名单、曝光与阅读统计。本平台只做转发、权限与审计；上游路径 `/api/manage/v1/announcements*`，设计见鱼搭 `docs/design/2026-12-17-公告：投放位置、曝光与阅读统计设计.md`。

| 路由（省略 `/api/v1/closet/announcements`） | 权限 | 说明 |
| --- | --- | --- |
| `GET ""` | `closet:announcement:read` | `page`（0 起）、`size`（1–100），筛选 `state`、`level`、`slot`、`q`（空值忽略，其他参数 400）；响应另带 `counts`（六种状态的数量，不受 state 筛选影响）；列表项带 `stats`，不含正文 |
| `POST ""`、`PATCH /{id}` | `closet:announcement:write` | 公告可写字段 `title, summary, body, level, action, closable, weight, startsAtMs, endsAtMs, placements, audience`（只收这些字段，类型与长度做粗校验，业务规则以鱼搭为准）；PATCH 另带 `revision` 与 `bumpContentVersion`；创建返回 201 |
| `POST /{id}/test` | write | `{revision}`，进入测试中，测试名单在 `audience.testers` |
| `POST /{id}/publish`、`POST /{id}/withdraw`、`DELETE /{id}` | `closet:announcement:publish` | 发布、撤下（`{revision, removeFromInbox}`）、物理删除，单独授权 |
| `GET /{id}`、`GET /{id}/image`、`GET /{id}/stats` | read | 完整公告、配图字节（草稿也可取）、统计（`contentVersion`、`from`、`to` 为 `YYYY-MM-DD`） |
| `PUT /{id}/image`、`DELETE /{id}/image` | write | 原始字节上传（`image/jpeg|png|webp`，≤2MB），删除返回完整公告 |
| `POST /audience-count` | read | `{audience}` → `{accounts, approximate, capped}`，不足 20 人时 `accounts:null, capped:true` |
| `GET /slots`、`PUT /slots/{slot}` | read / write | 三个位置（TOP_BAR、LOGIN、INBOX）的设置；PUT `{revision, enabled, maxItems(1-3), defaultFrequency, note}` |

操作人取已签名的 `X-Operator`（管理员用户名，与其他接口一致），鱼搭写入 `created_by/updated_by`；不再单独发送其他操作人头。

审计动作 `CLOSET_ANNOUNCEMENT_CREATE/EDIT/TEST/PUBLISH/WITHDRAW/DELETE/IMAGE/SLOT`，详情只有改了哪些字段名、状态与 `removeFromInbox`，不记标题、摘要、正文、按钮文字与测试名单。菜单 `closet-announcements`（组件键同名，权限 `closet:announcement:read`）。上游 `ANNOUNCEMENT_*` 错误：404 转 `NOT_FOUND`，409（版本冲突、位置冲突）转 `CONFLICT`，其余 4xx 转 `INVALID_PARAMETER`，均带鱼搭的中文说明。受众里不认识的条件类型原样透传，由鱼搭决定是否拒收。

契约快照已同步鱼搭管理接口 1.16.0，`ClosetContractSnapshotTest` 的 `USED` 登记了这 15 个上游操作。

## 游客体验管理（2026-12-17，鱼搭 #322）

没登录的人打开鱼搭时看到的内容和规则：总开关与限流、展柜账号、预览与发布快照、访问统计、访问记录与封禁。本平台只做转发、权限与审计；上游路径 `/api/manage/v1/guest*`，设计见鱼搭 `docs/design/2026-12-17-游客体验：先逛再注册与展柜账号设计.md`。

| 路由（省略 `/api/v1/closet/guest`） | 权限 | 说明 |
| --- | --- | --- |
| `GET /settings`、`PUT /settings` | read / write | 提交完整对象 `{enabledOverride, entries, limits, caps, rawRetentionDays, autoPublish}`，`enabledOverride` 为 null 表示恢复部署默认值；`enabled`、`deployDefault`、`clientIpSource` 只读，提交即 400；各数值范围在本平台先校验 |
| `GET /showcases`、`PUT /showcases/{variant}/account`、`DELETE /showcases/{variant}/account` | read / write / write | 三个分套 `FEMALE/MALE/DEFAULT`；绑定带 `{username, password, rightsConfirmed}`，未勾选使用权声明直接 400；上游的 401“账号或密码不正确”转成 400，不会被当作网关故障 |
| `POST /preview`、`GET /preview/{draftId}/media/{file}` | read | 预览草稿与预览图，响应一律 `Cache-Control: no-store` |
| `POST /publish`、`POST /snapshots/{version}/activate` | `closet:guest:publish` | 发布与切回旧版本，单独授权；发布被 ERROR 检查拒绝时 409，每条检查转成 `violations[{field: code, message}]` |
| `GET /snapshots` | read | 最多 3 个版本 |
| `GET /stats/overview`、`/stats/trend`、`/stats/breakdown` | read | 日期 `yyyy-MM-dd`，`metric`、`dim` 在白名单内，`days` 1–180 |
| `GET /visitors`、`GET /visitors/{visitorId}/events`、`GET /ips` | read | 含 IP 与浏览器信息，响应 `no-store`；页码沿用上游的 1 起，`size` 至多 200，筛选只有 `ip` |
| `GET /blocks`、`POST /blocks`、`DELETE /blocks/{id}` | read / write / write | 新增 `{cidr, reason(1–200), expiresAtMs|null}`，创建返回 201 |

审计动作 `CLOSET_GUEST_SETTINGS/BIND/UNBIND/PREVIEW/PUBLISH/ACTIVATE/BLOCK_ADD/BLOCK_DELETE`，详情只有分套、版本号、开关状态与错误码，不记密码、用户名、IP、网段与封禁原因。菜单 `closet-guest`（组件键同名，权限 `closet:guest:read`）。上游 `GUEST_*` 错误：401 转“账号或密码不正确”，404 转 `NOT_FOUND`，409 转 `CONFLICT`，429 转 `RATE_LIMITED`，其余 4xx 转 `INVALID_PARAMETER`，均带鱼搭的中文说明。

契约快照与 `ClosetContractSnapshotTest` 的 `USED` 已登记这 19 个上游操作；鱼搭契约 1.17.0 合入后须运行 `scripts/sync-closet-contract.sh` 更新快照。
