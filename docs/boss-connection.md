# BOSS浏览器实时搜索 0.3.0（2026-11-16）

恢复已登录Chrome会话的实时搜索和详情。不调用自行签名的接口；由官网自己的搜索/分页/岗位控件发出请求，只读取对应响应。不自动刷新、重新登录、处理验证码、重试失败，也不回退导入快照。**不是官方开放API，稳定性仍取决于官网。**

## 使用

1. Chrome打开chrome://extensions，启用或刷新原JobSpace扩展，版本0.3.0。如已移除，加载项目目录 apps/web/public/boss-extension。
2. 在官网打开 https://www.zhipin.com/web/geek/jobs?city=101020100 ，手动登录，确认上海职位列表能正常搜索。
3. JobSpace筛选条件选择“BOSS · 浏览器实时搜索”。点击“检查连接 / 显示配对码”，将本机配对码填入扩展“保存并连接”。原配对码可能仍可沿用。
4. 回平台搜索。招聘者身份通常未知，需取消“排除身份未知”才能包含这些岗位；仍执行猎头/代招及“某”字过滤。薪资私有字体无法核验时保持未知，需按需允许未知薪资。
5. 点击岗位读取完整详情。仅从当前官网列表对应卡片读取；翻页后旧卡片可能不再可读，需回到对应页。无结果不代表全站没有匹配岗位。

每次搜索跳过缓存，读取时间为本次响应成功时间，**不等于岗位发布时间，也不承诺按最新发布时间排序**。官网推荐顺序与召回由官网决定。详情成功响应最多缓存5分钟。BOSS平台和企业官网联合查询是两个来源，默认企业查询不会混入BOSS。

## 验证状态

恢复代码已通过34项Python测试、10项Java测试、3项Node测试及前端构建。浏览器夹具验证官网控件触发、页面不导航、验证失败停止和WebSocket连接竞态。当前真实浏览器控制连接超时，尚待用户启用扩展和登录后验收；不能把夹具通过当作真实BOSS岗位已读取。之前接入曾出现code37，故本次不声称已解决官网访问限制。

接口：GET /api/boss/connection（仅本机同源配对信息）；WS /api/boss/bridge（扩展来源+配对认证）；GET /api/boss/live/status、/api/boss/live/search?query=Java&city=上海&page=1、/api/boss/live/detail?securityId=...&lid=...&jobId=...；POST /api/searches 的source=boss，通用page。旧导入接口不恢复。

---
以下为旧版历史记录，旧导入/MCP等接口不代表当前存在：

# BOSS 实时搜索接入（插件 0.2.0）

UI → Java API → Python 来源适配与匹配 → Java WebSocket 通道 → Chrome 插件 → 已登录 BOSS 页面内的只读请求。详情由 UI 经 Java 通道直接读取。登录 Cookie 不出浏览器；本机配对码单独鉴权。MCP 是同一接口的工具封装，不提供额外权限。

## 使用

1. 启动工作台 `bash scripts/dev.sh`。
2. Chrome 在 `chrome://extensions` 加载或刷新 `apps/web/public/boss-extension`，允许 BOSS 网站访问，保持一个已登录的求职者标签页。
3. 工作台选择「BOSS · 实时搜索」，复制配对码，在插件「保存并连接」。旧配对码可沿用。
4. 工作台搜索、分页，选择岗位读取完整职位描述。招聘者缺少明确证据时为 unknown，不推断企业直招。

插件需要 Chrome 116+。只按用户操作读取固定搜索、详情路由；不会导航或刷新 BOSS 页面、发消息或投递。WebSocket 断线只重连本机通道，不重试 BOSS 请求。登录、安全验证与环境异常必须在官方页面处理。

**这是基于网站内部接口的本机会话接入，不是官方开放 API 或合作授权；持续可用性没有保证。** 页面通道连接和最近接口成功分别展示，不用本地旧岗位冒充实时结果。

## 接口

- `GET /api/boss/connection`：本机配对信息；不允许跨域读取。
- `WS /api/boss/bridge`：扩展来源，首帧本机配对码认证；仅固定 search/detail 操作，23 秒超时。
- `GET /api/boss/live/status`：通道与最近接口状态。
- `GET /api/boss/live/search?query=Java&city=上海&page=1`：单页实时列表。
- `GET /api/boss/live/detail?securityId=...&lid=...`：完整职位描述。
- `POST /api/searches`：`source=boss`，`boss_page=1..100`，经过 Python 确定性过滤和匹配。响应包含 `source_page`、`has_more`。
- 原 `/api/boss/import`、`/api/boss/jobs` 仍用于可选备份快照。实时失败不会自动回退到这些快照。

会话或平台拒绝返回 409 与平台错误。搜索失败保留上一次结果并明确提示；该结果不代表本次请求成功。服务仍是本机单用户，不用于公网部署。

## MCP

在 `services/mcp` 执行 `npm ci`，以 node 启动该目录的 `server.mjs`。工具：`boss_live_status`、`boss_live_search`、`boss_live_detail`，另有备份工具 `boss_import_status` 和 `boss_search_imported_jobs`。不返回 Cookie、配对码，不执行投递。

## 2026-11-14 实际验收与限制

真实搜索接口返回上海 Java 岗位 15 条、hasMore=true；实际详情接口返回「java研发工程师」完整职责及要求。Chrome 工作台使用 50K 上限门槛、排除中介、允许身份未知，显示 2 条匹配岗位，并成功显示完整职位描述。第 2 页请求成功、当前筛选下 0 条匹配；返回第 1 页时 BOSS 拒绝请求，code=37「您的环境存在异常.」，已停止继续请求。因此已验证搜索和详情链路，但稳定性验收未通过。

修复 WebSocket CONNECTING 状态发送的竞态：连接初始化互斥，事件处理只使用自身连接，并在发送前检查 OPEN。

旧版主动导入曾实际导入 8 条，7 条薪资通过本机 Vision OCR 识别，1 条保留未知。该快照不用于证明实时接口可用。

依据：[Chrome WebSocket 生命周期](https://developer.chrome.com/docs/extensions/how-to/web-platform/websockets)、[Chrome activeTab](https://developer.chrome.com/docs/extensions/develop/concepts/activeTab)。

实时通道在同一连接内缓存成功响应：搜索30秒、详情5分钟，最多64条，断线或新连接清空；失败不缓存、不重试。列表返回 `fetchedAt` / `cacheHit`，搜索结果传递 `source_fetched_at` / `source_cache_hit`，UI 明示读取时间与缓存命中。缓存不证明当前会话仍有效，也不以过期结果替代失败。

## 官网正常后的复测

用户确认官网手动搜索正常后，单次接口复核重新成功返回15条。新增成功响应短时缓存后，真实 UI 完成第1页查询、蚂蚁国际职位完整描述、第2页查询、返回第1页，以及重复查询的缓存时间标记。第2页筛选结果包含得物 Java 技术专家，40–70K·16薪。随后读取该条详情再次收到 code=37；已停止继续请求，页面保留列表。缓存减少重复读取，但没有解决间歇拒绝；目前无法确定平台错误根因，不能声称稳定接通。

新增缓存隔离断言通过（同页复用、页码不同发起新请求、保留原读取时间）；Python12项、Java6项与前端构建通过。

## 空结果排查

BOSS列表私有薪资字体保持未知，招聘者缺乏直招证据时也保持unknown。严格排除未知信息可能造成“采集13条、筛选0条”。UI现显示本次读取/筛选数量，提供明确的“允许待核验岗位”按钮，只调整未知薪资/未知身份选项，需用户重新搜索，不自动放宽其它条件，也不把未知判为满足50K或直招。

## 最新：0.4.0持续同步

用户已升级扩展并实测官网搜索/详情自动同步和平台即时筛选。请以[boss-sync.md](boss-sync.md)为当前流程：筛选无需重搜；显式保存后才写历史并支持CSV/草稿。
