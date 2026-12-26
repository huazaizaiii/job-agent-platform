# 接口契约

公共 API 端口 8080，内部 Agent 端口 8001。工作台面向本机单用户，未提供多用户登录。

| 方法 | 路径 | 含义 |
| --- | --- | --- |
| GET | `/api/health` | Java 存活状态 |
| GET | `/api/platforms` | 查看各来源适配器的能力和接入状态 |
| POST | `/api/searches` | 同步执行搜索，返回任务 ID 和结果 |
| GET | `/api/searches/{id}` | 按任务 ID 读取已保存结果 |
| GET | `/api/searches/{id}/export.csv` | 导出搜索结果 CSV |
| POST | `/api/applications/drafts` | 创建或返回同一岗位的既有草稿 |
| GET | `/api/applications/drafts` | 草稿列表 |

搜索请求：

```json
{
  "resume_text": "Java 开发八年，使用 Spark、SQL、Flink、Kafka、Airflow 建设数据平台。",
  "keywords": [],
  "city": "上海",
  "salary_upper_min_k": 50,
  "include_negotiable": true,
  "exclude_agencies": true,
  "exclude_unknown_recruiters": true,
  "experience_years": 8
}
```

`salary_upper_min_k` 指岗位月薪区间上限门槛，50 包含在内。面议只有在 include_negotiable 开启时纳入。经验按公开的最小／最大年限做硬过滤。空关键词从简历提取；非空关键词最多十个，按 OR 语义检索演示岗位标题及技能描述。

返回 `{id, createdAt, resumeVersion, result}`。result 包含 `mode=demo_rules`、`keywords`、`trace`、`matches`、`total_collected`、`notices`。match 包含 `job`、`score`、`matched_skills`、`gaps`、`evidence`、`explanation`。虚构岗位 `url=null`、`is_demo=true`。

草稿请求：

```json
{"searchId": "搜索结果 id", "jobId": "demo:data"}
```

返回草稿 `status=DRAFT_ONLY`。岗位必须属于该任务；不存在返回 404。重复请求返回原草稿及原简历版本。错误条件返回 400，Agent 无法连接返回 502。JSON 字段：搜索请求／内部结果采用 snake_case，Java 外层任务和草稿采用 camelCase；前端类型明确对应，后续统一命名时通过契约升级处理。

内部 `/search` 请求与 SearchRequest 一致，结果不含 Java 任务外层；内部 `/health` 和 `/capabilities` 可用于调试。


## v0.2增量

POST /api/resumes：multipart的file字段，接受PDF/DOCX/TXT，返回id、name、text、createdAt（不返回原文件Base64）。GET /api/resumes列出已保存文本。GET /api/searches列出历史结果。

POST /api/searches增加source（demo默认，或greenhouse）、include_unknown_salary（默认false）、use_llm（默认false）。原搜索请求仍兼容。未披露薪资不等于面议；真实来源招聘者身份unknown。城市“不限”可查询所有地点；上海也匹配Shanghai。草稿根据岗位真实is_demo标记，仍仅DRAFT_ONLY。

重启后数据保留在H2文件库。每次搜索保存独立文本快照，可从简历列表取回；不是编辑版本的父子关系。模型解释最多前两条，无法调用或引用校验失败时在notices注明回退。源失败不会用demo替代。

## BOSS导入增量

接口与权限详见docs/boss-connection.md。旧版 source=boss 的快照查询已被下述实时接入替换。插件可提交salary_image（当前字体渲染的PNG data URL）；仅作本机识别，不存储图片。结果增加salary_raw、salary_method和salary_display，识别不足时数值薪资为null。导入响应包含salaryUnverified计数。MCP只读工具为boss_import_status与boss_search_imported_jobs。

## BOSS 0.2.0 实时接口

`source=boss` 使用实时接口；请求增加 `boss_page`（默认1，1–100），结果含 `source_page`、`has_more`，Job 含详情定位字段 `boss_security_id` 和 `boss_lid`。通道状态 `/api/boss/live/status`，单页列表 `/api/boss/live/search`，详情 `/api/boss/live/detail`。通道、会话、验证失败返回409并保留实际错误，不自动回退快照。固定参数与认证见 [BOSS说明](boss-connection.md)。

实时通道在同一连接内缓存成功响应：搜索30秒、详情5分钟，最多64条，断线或新连接清空；失败不缓存、不重试。列表返回 `fetchedAt` / `cacheHit`，搜索结果传递 `source_fetched_at` / `source_cache_hit`，UI 明示读取时间与缓存命中。缓存不证明当前会话仍有效，也不以过期结果替代失败。

## 当前来源切换：小红书

BOSS 路由、来源与插件已移除，上述 BOSS 章节仅为历史变更记录。新请求 source 仅支持 demo、greenhouse、xiaohongshu；boss_page 改为通用 page，默认1。新增 GET /api/sources/xiaohongshu/jobs/{id}；统一结果 source_total 为官网候选总数。详情见 [小红书接口](xiaohongshu.md)。

## 多维匹配 evidence_v2
match 新增 matching_version、skill_coverage、confidence、evidence_coverage、dimensions、requirements、blockers、unassessed_requirements。score 现在是多维材料证据评分，旧历史不回写。分项状态、权重与限制见 [匹配说明](matching.md)。

## 多企业异步查询

- `GET /api/companies`：返回配置企业 `{id,name,url}` 数组；目录不代表每家已稳定接通。
- `POST /api/enterprise-searches`：沿用搜索请求，增加 `source="enterprise"`、`company_ids`。省略或空数组表示全部配置企业；未知ID返回400。响应批次 `{id,createdAt,status,entries}`，后台逐家查询。最多2个活跃批次，超限429。
- `GET /api/enterprise-searches/{id}`：轮询进度。entries项含 `company,status,message,searchId,count`。成功条目 `searchId` 可通过原 `/api/searches/{id}` 获取匹配结果，**每家最多10条**。
- 企业状态：PENDING、RUNNING、SUCCEEDED、LOGIN_REQUIRED、ACCESS_RESTRICTED、NOT_CONNECTED、FAILED。成功读取但无匹配也是SUCCEEDED/count=0。批次状态RUNNING、COMPLETED、PARTIAL、FAILED、INTERRUPTED。
- 仅成功企业显示结果标签，失败企业显示独立原因；服务重启时未完成任务标记中断，不自动请求官网。
- 内部 `GET /companies` 返回目录；内部 `/search` 的 `source=enterprise` 必须指定单个 `company_id`。内部来源错误返回502及 `{detail,error_code}`，Java负责隔离为企业状态。

原来源也继续支持 demo、greenhouse、xiaohongshu。`company_ids` 只用于批次，`company_id` 用于单企业搜索；企业搜索的返回岗位增加 `company_id`，source为enterprise（小红书沿用xiaohongshu）。详情随成功结果保存，UI直接展示；小红书仍可主动重新读取官网详情。

## BOSS 0.3.0恢复
source=boss与page恢复支持，连接/搜索/详情接口及约束见[boss-connection.md](boss-connection.md)。搜索不使用缓存；接口读取时间不等于岗位发布时间。旧导入接口不恢复。

## BOSS持续同步
新增 `/api/boss/sync`、`/api/boss/sync/match`、`/api/boss/sync/save`；接口及版本冲突处理见[boss-sync.md](boss-sync.md)。

## BOSS两阶段处理（0.4.1）
POST /api/boss/sync/jobs 接收 {version} 返回mode=boss_synced及unscored岗位，不依赖简历。POST /api/boss/sync/match才执行简历匹配与筛选。Job新增salary_image（PNG data URL），salary_method=local_ocr标记本机识别；unverified_font仍保持未知数字，UI用原图展示。

## 智联与猎聘
新增 /api/platform-sync/{zhaopin|liepin} 及/jobs、/match、/save；与BOSS隔离。使用与限制见[portals.md](portals.md)。


猎聘已从浏览器同步切换为官方授权API搜索，新增GET/POST /api/liepin/auth及POST /api/liepin/search。实现与真实授权验收边界见[猎聘API](liepin-api.md)。智联仍为浏览器同步，内部搜索API未验证。


智联已切换为[官网只读API直连](zhaopin-api.md)，新增POST /api/zhaopin/search（query、city、page）。上海、关键词、单页15条和手动分页在平台内完成；成功候选先展示，再按简历匹配。无需扩展或每次跳转，内部接口可用性可能变化，完整JD读取尚未实现。


当前入口升级为[简历驱动Agent](resume-agent.md)：选择简历后自动分析方向、复用缓存并查询企业和招聘网站。新增/resume-agent/plan与/resume-agent/searches（均为/api下POST），BOSS默认跳过。真实来源限制与当前范围见说明。


岗位偏好升级roles_v2_java_bigdata：具备Java和大数据技能证据的简历优先检索“大数据”，补充“数据开发”和“Java”，最多3个独立方向查询。先按岗位方向分档：Java与大数据同时涉及优先，纯数据或Java其次，其余最后；同档再按原证据评分排序，分数不加分。JobMatch新增role_priority（0/1/2）、role_preference、preference_evidence。方向排序在前10条截断之前执行；摘要明确标待核验，SQL/Kafka单独出现不等同大数据，JavaScript不当Java，否定技能不计入。旧分析缓存随版本升级失效。


专业招聘网站采集升级：智联、猎聘每站最多100个去重候选，按最多3个关键词轮流分页（15/20条每页），全部评分后再按条件与方向过滤，最多保留100条；企业官网仍最多10条。不承诺一定取得100条。新增结果字段scored_count、collection_limit、collection_requests、collection_stop_reason、collection_complete；UI显示采集/评分/保留数量。每站最多12次请求、90秒调度预算，分页间隔1.2秒；重复页、无下一页、验证、限流或预算耗尽停止，不自动重试。后续页失败保留本轮已取得候选并明确标记未完成；第一页失败则该站失败，不使用历史岗位。自动搜索专用Java客户端允许150秒读取，不延长普通接口超时。


企业账号连接：新增逐企业“登录官网／验证查询／关闭连接”按钮与GET /api/enterprise-connections、POST /api/enterprise-connections/{id}/{open|verify|close}。独立Chrome保存本机登录，现有企业连接器复用同源会话；仅实际查询成功标记通过，未适配或受限仍明确失败。需要本机Google Chrome及Playwright依赖。见[使用说明](enterprise-connections.md)。


新增JobSpace自有BOSS MCP：官方SDK+stdio、5个只读工具，复用本地/api/boss接口与扩展，并将成功查询写入.local/boss-mcp.sqlite。当前第一页能力，完整分页及公司条件筛选仍未实现。配置与边界见[自有MCP](boss-mcp.md)。


2026-12-07：BOSS新增“先采集企业目录”模式及独立H2企业目录表。默认全部企业筛选从数据库读取；目录完成后另行启动岗位采集。实际官网尝试遇到登录/安全验证，尚无真实企业入库，不宣称全站采集完成。流程、接口和验证范围见[企业目录采集](boss-company-collector.md)。


GET /api/boss/collector/browser：专用采集浏览器诊断，pages包含脱敏url/closed，events包含opening/navigation/closed/crashed/navigation_failed及时间。不返回Cookie、查询参数或账号信息。


2026-12-07更新：BOSS仅保留自动采集。通过扩展0.7.0在常用Chrome原窗口新建标签页，复用登录，无需手动同步；不再启动隔离Chrome。实际已保存当前页28家企业，默认全部企业；未知后续分页时明确暂停。握手增加version、supportsCompanyCollection，任务status增加transport=EXISTING_CHROME_TAB及connection；采集步骤不缓存。


## 三批规模与岗位关键词采集（2026-12-07）

生产扩展版本0.8.0。UI按10000人以上、1000-9999人、500-999人顺序读取三批公司目录，每批仅当前页，不查目录下一页；按公司ID合并去重。只代表三批当前页，不代表全站企业。目录完成后点击“并发采集企业岗位”。

岗位最多同时处理两个企业，各自独立标签页；依次选择技术、城市、薪资，再输入搜索词。默认上海、50K以上、spark。详情要求关键词选填，留空跳过详情匹配。上传/选择简历后使用本地已缓存的分析计划生成关键词，输入可调整。已有岗位数据时应新建任务修改采集条件，避免混合条件。

所有搜索结果均保存，企业岗位自动翻页，只有已核验分页状态才推进；未知分页保留当前页并标记。读取完整JD后，要求段同时肯定出现搜索词和要求词才jointMatch=true；JavaScript不算Java，明确无需Java不算肯定要求。填写详情要求关键词但尚未读取完整描述时标记 SUMMARY_ONLY。未填写时标记 SKIPPED，跳过匹配。该标记是可解释关键词证据，不等于综合简历匹配评分。

新增POST /api/boss/collector/start-batches与/configure，JSON字段salary、city、keyword、requiredKeyword；默认50K以上、上海、spark，requiredKeyword 选填。GET任务增加companyBatches、batchIndex、filters；岗位增加requirements_text、jointMatch、keywordEvidence。匹配Python接口前移除新增元数据，保持Capture契约。页面/岗位/游标仍事务写本地H2。

验证：Java35项、Chrome合成测试5项、前端构建通过，包括三批仅第1页、企业去重、规模核验失败拒绝入库、两企业同时执行、未命中岗位保留。真实采集结果以当前任务状态为准。

真实验收更新：三批目录各读取1页，去重后84家企业已写本地H2。初次岗位联调发现技术标签带数量后缀，已修正并通过第6项Chrome测试；岗位任务已暂停，等待扩展重新加载后继续真实筛选/详情验收，尚不声称已取得真实岗位。


## 增量岗位同步与规模覆盖（2026-12-07）

扩展0.9.0。企业标签缩小，只保留名称、人数规模、累计同步岗位数。目录按三个人数规模分别事务替换；新批次的规模、结构验证失败则回滚并保留旧企业，其他规模不受影响。迁移从已验证目录页补齐现有84家企业规模。企业目录和永久岗位数据独立，覆盖企业不删除历史岗位。

企业目录结束后独立“采集岗位（2个线程）”按钮，每个线程独占一个企业标签，依次进入公司简介、招聘职位、技术、城市、薪资、企业内关键词搜索、完整详情及分页。已完成企业释放标签。失败企业单独记录，登录或安全验证暂停。

新增boss_job_catalog永久岗位表，以BOSS岗位ID跨任务唯一去重。已有岗位跳过详情获取，不覆盖首次同步时间；页面扫描仍需读取以发现新增岗位。boss_collect_jobs保留任务与岗位的关联。原任务岗位按最早采集时间迁移，全局岗位列表不因重新查询企业消失。已完成岗位任务可以重新启动一轮，保留企业清单并从第1页扫描。

字段：title、salary（未核验字体时保留salary_image）、location、experience、education、description、work_address、posted_at（官网披露时）、firstSyncedAt（本机首次入库时间）。未披露/未读取字段保留空值，UI明确说明，不能把同步日期当作官网发布日期。

新增GET /api/boss/collector/stats：total、todayNew、runNew、timezone=Asia/Shanghai、daily（近30日date/count）。UI显示本次/今日新增和每日新增柱图，重复岗位不增加统计；企业标签只展示累计同步岗位数。GET /jobs及本地匹配改为永久岗位目录；新增采集元数据在转发Python匹配前移除。

回归覆盖：不同任务重复采集不新增、不改日期；规模成功仅覆盖对应批次，结构错误删除回滚；两个企业并发；详情中的经验、学历、地址字段提取。真实岗位联调结果单独记录，不将合成测试数据混入生产库。


企业目录保存后，扩展逐家打开招聘页，选择技术、城市和薪资并搜索关键词。核验通过后才保存当前企业的岗位查询链接。后续相同条件优先使用该链接，逐项检查页面，自动补齐官网没有恢复的条件。重新查询企业目录时会复用已保存的查询链接。

## BOSS 岗位库和每日新增（2026-12-21）

### BOSS 岗位搜索和 HR 分组

`GET /api/boss/collector/jobs` 在分页前应用以下参数，保留原有日期、企业和分页参数。

- `q` 可选，最多 100 字符。对岗位名、企业、HR、地点、薪资、经验、学历、摘要、描述及历史标签进行不区分大小写的字面子串搜索。包含已合并记录的标签与描述。当天企业计数也应用搜索词，趋势统计独立。
- `sort` 默认 `HR`，按规范化的 HR 显示名及企业 ID 分组排序，组内最新入库优先，缺少有效 HR 或企业 ID 的排在末尾。`FIRST_SEEN_AT` 和 `OLDEST` 分别按首次入库时间倒序和正序排列。未知排序值返回 400。
- `hrName` 按规范化姓名精确匹配，必须同时传具体的 `companyId`。只传姓名、空白姓名或缺少企业 ID 返回 400。
- `hrJobCount` 统计同 `companyId`、同规范化 HR 显示名的未删除去重岗位。传 `date` 时只计上海时间当天首次入库的岗位，未传时统计所有日期。分页、排序和 `q` 不影响计数。打开 HR 对比时沿用所选 `date` 并传 `companyId` 和 `hrName`，不传 `q`。
- `hrGroupNumber` 为当前目录的分组序号，供前端配色和标注。日期、搜索、排序及翻页不改变编号，目录变动后编号可能变化。缺少企业 ID 或有效 HR 时，以及回收站列表中，这两个数字均为 0。编号不能证明招聘者身份。

### BOSS 岗位删除和恢复

- `GET /api/boss/collector/jobs` 默认只返回在库岗位。传 `deleted=true` 获取回收站，支持相同的搜索、筛选和分页。列表项的 `catalogId` 是合并后的主记录 ID，可能与展示链接的岗位 ID 不同。删除和恢复都使用 `catalogId`。
- `POST /api/boss/collector/jobs/delete` 和 `POST /api/boss/collector/jobs/restore` 都接收 `{"ids":["job1","job2"]}`。单个操作传一个 ID。成功返回 `{"count":2}`，按主记录数计。空列表、重复或格式无效的 ID 返回 400。如果岗位不存在、已合并到其他岗位或已不在预期状态，整批回滚并返回 409。
- 删除只改变本机岗位库状态。已合并记录一起移动，再次采集同一岗位仍保留在回收站。恢复保留原始首次入库时间。`GET /api/boss/collector/stats` 的 `deleted` 返回回收站岗位数，其他岗位统计及简历匹配排除已删除岗位。采集任务和执行历史仍记录当时采集结果。

### 历史接口和每日新增

工作台已移除道友 API 与历史导入入口，不再轮询 /api/boss/feed。下列兼容接口保留，现有调度计划不因界面变化而改变。浏览器企业采集及旧的 /api/boss/live/search 继续独立工作。下列接口由 Java 提供，走 Python 来源适配器，无须启动 Chrome。仅用于本机。道友为第三方服务，未验证真实密钥和数据授权。该入口不接受 BOSS 登录信息。

| 方法和路径 | 请求与响应 |
| --- | --- |
| GET /api/boss/feed | configured、fromEnv、archiveAvailable、running、plan、last。configured 只说明有密钥，last 是上次任务或 null |
| POST /api/boss/feed/key | JSON 包含 key，仅填写道友 API 密钥。存入本机 .local/boss-daoyou.key，文件权限 0600。返回 configured、fromEnv、archiveAvailable。已通过环境配置时返回 409 |
| POST /api/boss/feed/run | 传计划字段，立即查询，不修改计划。返回一次任务报告 |
| POST /api/boss/feed/plan | 保存并返回计划。启用后上海时间 09:00 起每分钟检查，当日只自动执行一次。服务晚启动会在当天补一次，跨天不补。手动同步独立计算 |
| POST /api/boss/feed/archive | 空对象。仅导入本机 .local/boss-mcp.sqlite 中已保存的岗位，按最早能追溯的页面时间记账，缺失时使用 jobs.fetched_at。返回任务报告 |
| GET /api/boss/collector/stats | 保留 total、todayNew、runNew（企业采集）、timezone。近 30 天 daily 每项含 date、count、apiStatus。当日最后一次结束的第三方查询状态或 NOT_RUN，独立于入库量 |
| GET /api/boss/collector/jobs?date=2026-12-05 | 可选 date 对应首次发现的上海自然日，可与 companyId、offset、limit 组合。origin 为 DAOYOU 或 MCP_ARCHIVE，原企业采集没有此字段 |

普通岗位列表未传 `date` 时返回全部日期的 `companies`，传入 `date` 时返回当天新增的 `dailyCompanies`。每项含 `name` 和 `count`，按岗位数降序、同数按名称升序。全部日期下，若同名记录都属于同一个已知企业 ID，还会返回 `id`。按 `hrName` 单独对比岗位时无需返回全部日期的企业列表。

企业标签按去除首尾空白的展示名合并，应用日期和 `q` 搜索条件，统计所有分页，不受企业筛选和岗位排序影响。无岗位时返回空数组。可传非空 `companyName` 精确筛选 `items` 和 `total`，此时 `companyId` 只能省略或为 `all`，否则返回 400。HR 分组仍严格使用企业 ID。

计划示例

```json
{"keyword":"Spark","city":"上海","pages":1,"enabled":false}
```

keyword 1–60 字，city 2–20 字，pages 1–5。每页一次第三方请求，可能计费。缺少密钥或运行冲突返回 409。报告含 id、source、scheduled、startedAt、finishedAt、pages、received、added、status。执行中为 RUNNING，成功为 COMPLETED，hasMore 表示仍有后续页。来源失败或页结构不符时，任务报告状态为 FAILED 或 PARTIAL 并包含 message。HTTP 200 只表示返回了任务报告，需要检查 status。分页失败不撤销此前整页提交，不使用旧结果替代。received 是已提交页的原始条数，added 是本次真正插入的不同岗位数，不一定计入今天。

Python 内部接口为 GET /boss/feed、POST /boss/feed/key、POST /boss/feed/page（keyword、city、page）及 GET /boss/feed/archive?offset=0。只向固定道友接口发送服务密钥与搜索条件，不传简历、BOSS Cookie。列表与历史来源均按摘要入库，不推断直招和发布时间。

## 2026-12-22 · BOSS 浏览器通道 0.12.2

主动 search、detail、catalogDetail、companyCollectStep 在同一 Chrome 配置下串行执行，主动操作开始时间至少间隔 1 秒。新版取消本地滚动小时上限，扩展重载后保留最近一次主动操作的时间。请求、岗位字段与现有任务状态结构保持不变。

- 扩展 0.13.6 在另一个操作占用时返回 `REPLAYING` 和 `reason=BROWSER_BUSY`，单次操作超出 19 秒返回 `PAUSED` 和 `reason=BROWSER_TIMEOUT`，消息包含最近操作阶段。Java 等待响应上限为 23 秒。连续 5 次忙（兼容旧版提示）或同一页连续 60 次 `REPLAYING` 后暂停并保留页码。继续后重新计数，不自动重放超时操作。
- 企业采集在间隔内返回 REPLAYING，等待期间只与扩展本地通信。旧版小时上限导致的 PAUSED 任务仍需手动继续。
- 检测到登录、验证或频繁访问等页面提示时返回 NEEDS_LOGIN。先确认官网恢复，再在扩展弹窗中解除暂停并手动继续。已入库的整页保持不变。
- 实时查询遇到间隔或暂停时返回 409，附带原因。缓存命中、被动页面同步和 /api/boss/feed 独立于这套限制。

## 2026-12-22 · BOSS 摘要入库与按需详情（扩展 0.11.0）

三批企业岗位采集更新后，单家企业分页未确认时企业状态为 `BLOCKED`，已保存当前页且页码不推进。其他企业仍可继续处理。恢复优先处理未阻塞的企业，整批仅剩阻塞企业时再次继续可重试。识别出的跨企业推荐卡片仅保留在原始页，不计入岗位与每日新增。重复分页、登录验证与限流仍停止整轮。

- 企业采集每页单次返回已核验列表，Java 按页批量查询岗位 ID 并在同一事务保存岗位、任务关联和分页游标。扩展不再接收 knownJobUrls，也不会逐条打开详情。
- `GET /api/boss/collector/jobs` 保留原有字段。full_description 表示是否已有完整描述。企业采集的 searchTerm 和 requiredTerm 为本次采集的关键词，只有已读完整要求且满足双关键词时 jointMatch 为真。仅摘要或无关键词不判为匹配。
- `POST /api/boss/collector/jobs/{jobId}/detail` 接受已入库的 BOSS 岗位 ID，空请求体或空对象均可。返回更新后的岗位内容。已保存完整描述时直接从 H2 读取，否则通过扩展的 catalogDetail 动作读取指定岗位。沿用主动操作的间隔、额度和验证暂停规则。核对岗位 ID 后更新描述、工作地点、年限、学历和官网披露的发布时间，不更改首次发现时间或新增量。格式错误 400，未知岗位 404，并发、未连接、验证、限频或不可读 409，详情 ID 或正文不符 502。失败保留摘要。
- MCP 工具的返回契约见 [MCP 文档](boss-mcp.md)。原先读取搜索结果 jobs 数组的客户端应显式传 includeJobs=true。页面快照仍保存在本地 SQLite，默认的计数仅覆盖当前读取的一页。

### 0.12.2 企业采集间隔

接口和字段保持兼容。扩展在打开页面、切换筛选、搜索及翻页前检查主动操作间隔。已选条件和只读检查不重置计时。筛选、搜索、翻页后的本地检查间隔为 1 秒，最多 6 次。未核实筛选或搜索结果更新时返回 PAUSED，未确认翻页进度时返回 BLOCKED，官网限制仍返回 NEEDS_LOGIN。

## BOSS 企业岗位查询链接（扩展 0.13.1）

- GET `/api/boss/collector` 新增 `queryLinksSaved`，表示当前任务匹配当前筛选组合的查询链接数。`recruitmentLinksSaved` 仍统计基础入口。任务企业与 GET `/api/boss/collector/companies` 的 items 可带 `queryUrl`。原 `recruitmentUrl` 保持不变。
- POST `/api/boss/collector/start-batches` 在企业目录完成后自动补齐链接。旧目录可先 POST `/api/boss/collector/configure`，再 POST `/api/boss/collector/resolve-links`。后者只适用于已取得目录、未运行且任务还没有保存岗位的情形。已匹配的链接会跳过。保存链接不影响每日新增。
- 扩展的 company-link 阶段在核验企业身份、三项筛选和关键词搜索后返回 LINK_OK、verified、filters_verified、keyword_verified、recruitmentUrl 和 queryUrl。Java 持久化到 boss_company_queries，按企业 ID、职位类型、城市、薪资及搜索关键词隔离。详情要求关键词不参与选址。只接受本企业 https://www.zhipin.com 的招聘路径和筛选参数白名单，清除跟踪参数、片段与页码。
- POST `/api/boss/collector/start-jobs` 和 `/new-job-run` 优先打开完全匹配的已核验链接。缺少精确匹配时，Java 仅从相同企业、职位类型、城市和薪资的已核验链接派生导航地址，仅替换唯一的 `query` 参数，按 UTF-8 编码。派生地址只发给扩展，核验并提交首页前不计入 `queryLinksSaved`。暂停的企业续采时使用新的浏览器上下文标识，原任务 ID 与页码不变。若页面未恢复部分条件，扩展只补齐缺失项并重新核验。查询链接缺失时直接在本次岗位采集过程中建立，随首页提交。切换条件不会覆盖其他组合。无法确认筛选或搜索结果更新时不写入未核验链接。

仅保存链接时，如果搜索框与官网 URL 中的关键词完全一致，且企业和三项筛选均已核验，即使岗位列表没有变化也允许保存地址。此时不读取岗位入库。若关键词状态无法核验，标记该企业 BLOCKED 并继续其余企业。岗位采集仍须核验页面已恢复相应搜索或列表已更新。

### BOSS 岗位卡片的采集条件与招聘者

- `GET /api/boss/collector/jobs` 的 `items[]`、`POST /api/boss/collector/jobs/{jobId}/detail` 的响应和 `POST /api/boss/collector/match` 的 `matches[].job` 可包含字符串 `searchTerm`、`requiredTerm`、`hrName`。前两项来自对应岗位的采集条件，缺失时不使用当前表单的值。它们不表示已命中关键词。
- `hrName` 为页面公开的招聘者显示名，缺失时省略。扩展 0.13.2 从对应岗位卡片或已核对岗位 ID 的详情页读取。Java 也从固定格式的企业列表摘要识别显示名，一次性回填旧岗位。详情未提供时保留已有值。姓名不决定招聘者类型，新增字段不传给匹配服务。更新这些字段不会更改首次入库时间。

### BOSS 岗位去重和合并标签

- `GET /api/boss/collector/jobs` 的 `items[]`、`POST /api/boss/collector/jobs/{jobId}/detail` 和 `POST /api/boss/collector/match` 的 `matches[].job` 增加 `keywordLabels: string[]`。历史和本次搜索及详情要求关键词共同去重。统一全半角、大小写和空白后比较，保留首次记录的写法。未记录时为空数组。单个 ID 的 `searchTerm`、`requiredTerm` 和 `jointMatch` 仍是该 ID 本次的核验条件和结果。合并标签不参与匹配打分。
- 官网岗位 ID 仍为原始存储的主键。在同一企业 ID 内，岗位名和非空 HR 显示名都一致的不同岗位 ID 合并展示，HR 未知时按原 ID 处理。保留全部原始记录，优先展示有完整描述的记录，返回其对应 URL。每日统计按组内最早首次入库时间计算。列表分页、企业计数、任务计数、匹配与统计都按合并后的岗位计算。补全 HR 后重新计算归组。
- `POST /api/boss/collector/new-job-run` 接收与 `/configure` 相同的 JSON 条件。要求已完成企业目录查询，任务正在运行或目录未完成时返回 409。创建新的任务 ID，复用同条件的查询链接，从各企业首页开始。之前的任务进度不再是当前进度，已入库岗位和关键词保留。继续现有进度仍调用 `/start-jobs`。

### BOSS 采集范围和目录删除

`GET /api/boss/collector` 的 `companies` 包含当前任务目录。每家企业的 `status`、`message`、`nextPage`、`pagesSaved`、`jobsSaved` 分别表示状态、原因、续采页码、本轮页数与本轮岗位数。`inScope` 表示是否属于本轮，`targeted` 表示本次是否选中。旧任务省略这两个字段时按 true 处理。目录接口 `GET /api/boss/collector/companies` 的 `jobsSaved` 为累计岗位数。

`POST /api/boss/collector/start-jobs` 支持以下请求。续采只传当前任务 ID 和非空的企业 ID 数组。

```json
{"taskId":"当前任务ID","companyIds":["企业ID一","企业ID二"]}
```

续采保留任务、关键词、页码和未选企业状态。单独续采只传一个 ID。若选中企业均完成，其他企业仍未完成，任务为 `PAUSED`。选中企业仍有阻塞时为 `BLOCKED`。遇到登录验证、访问限制或用户暂停时停止本次执行。

加上 `filters` 会新开一轮，从选中企业的第 1 页开始，生成新任务 ID 并保留历史岗位。未选企业保留在目录中，可在下次新开一轮时选中。

```json
{"taskId":"当前任务ID","companyIds":["企业ID一"],"filters":{"city":"上海","salary":"50K以上","keyword":"flink","requiredKeyword":"java"}}
```

新一轮的 `filters.requiredKeyword` 和 BOSS 定时任务的 `definition.requiredKeyword` 均可省略、传 null、空字符串或纯空白。此时仅执行搜索和列表筛选，岗位的 `requiredTerm` 为空字符串，`keywordEvidence` 为 `SKIPPED`，`jointMatch` 为 false，历史标签保留。填写时仍按原规则验证完整描述。续采不传 filters，沿用原轮次条件。

旧客户端无请求体或空对象仍使用原始启动逻辑。定向请求数组为空、含 null 或重复 ID 时返回 400。任务过期、正在执行、目录未完成、企业不存在、续采企业已完成或超出本轮范围时返回 409。

`DELETE /api/boss/collector/companies/{id}?taskId=当前任务ID` 在事务内删除企业目录项、该企业的查询链接和任务中的企业，返回最新任务。前端携带当前任务 ID 防止误删新任务的企业。企业不存在返回 404。执行中、目录未完成或任务已更换返回 409。历史页、岗位、标签和首次入库日期保留，重新查询目录可再次发现该企业。

### BOSS 企业岗位分页和无岗位结果

`GET /api/boss/collector` 返回的 `companies[]` 继续使用 `status=COMPLETED` 表示完成。`emptyResult` 为可选字段，目录接口 `/companies` 同步此字段。

- `EXPLICIT` 表示官网首屏明确提示无匹配岗位。
- `INFERRED` 表示首屏在核验条件并等待后仍未发现列表，按本轮无岗位完成。旧版已记录的“未识别到企业或岗位列表”仅在本轮范围内、企业岗位阶段、页码为 1、本轮已保存的岗位数为 0 时转换。已存页面中没有有效岗位的情况也适用。不会生成虚构岗位或新增记录。
- `paginationEvidence` 是最近一次保存页面的可选判断依据。`NEXT` 表示下一页可用，`APPENDED` 表示滚动追加，`END` 表示看到了末页证据，`STABLE_END` 表示滚动后连续三次观察列表不变，`EMPTY` 表示空结果，`UNKNOWN` 表示仍需确认。
- `POST /start-jobs` 的续采参数不变。Java 检查扩展返回的页码、空列表与下一页标记是否一致。检测到冲突保留原进度。已完成的企业自动跳过，新开一轮会清除上轮的判断标记。
- `GET /api/boss/companies/page` 可在已打开的企业招聘页返回只读 `pagination` 诊断，包含 `verified` 和可用时的 `has_next` 或 `canReveal`，不会触发翻页。

### 停止 BOSS 企业查询与岗位采集

`POST /api/boss/collector/stop` 接收 `{"taskId":"当前任务 ID"}`。返回当前采集任务。过期 ID 返回 409。已完成或已停止时重复调用不改变结果。运行时先进入 `STOPPING`，正在进行的浏览器操作结束后忽略其结果并标记 `STOPPED`。暂停或阻塞时直接停止。已提交页、岗位、企业、每日统计保留。停止后需新开一轮，`/resume` 不重启已停止的任务。

扩展 0.13.5 区分首屏卡片字段缺失与翻页后的空列表。首屏只有列表外的推荐链接时不作为卡片异常。首屏经过核验且没有下一页信号，剔除跨企业推荐后没有有效岗位时记为推定无岗位。旧扩展 0.13.4 的混合提示“岗位卡片字段不完整或翻页后列表为空，保留页码”仅在岗位阶段、本轮范围内、阻塞于第 1 页、已存 0 页和 0 岗位且无分页证据时按 `INFERRED` 处理。此判断不代表官网明确返回空结果。

### 定时任务

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| GET | `/api/schedules` | 返回全部本地任务和执行记录，可续采时附上 `resumeTaskId`，无断点时为空 |
| POST | `/api/schedules` | 创建任务 |
| POST | `/api/schedules/{id}` | 修改任务，保留执行记录 |
| POST | `/api/schedules/{id}/enabled` | 传入 `{"enabled":true}` 或 `{"enabled":false}`，不终止当前执行 |
| POST | `/api/schedules/{id}/run` | 手动触发已开启的任务，返回已接受的执行状态 |
| POST | `/api/schedules/{id}/resume` | 传入 `{"taskId":"列表中的 resumeTaskId"}`，按原断点继续 BOSS 或企业官网采集。返回已接受的计划，进度由列表轮询获取 |
| DELETE | `/api/schedules/{id}` | 删除任务与调度记录，返回剩余任务列表，保留采集结果 |

续采会新增一条手动执行记录，保留本轮累计计数、原筛选条件和下一次调度时间。断点必须属于该计划和当前采集轮次。计划关闭、平台忙、断点过期或不匹配时返回 409。已停止任务及简历匹配任务没有可用断点。后续触发被跳过时，最多保留 10 条记录，优先保留唯一可用的断点。

创建和修改使用相同的请求体。

```json
{
  "enabled": true,
  "definition": {
    "name": "上海技术岗",
    "platform": "boss",
    "cron": "0 9 * * MON-FRI",
    "city": "上海",
    "salary": "50K以上",
    "keyword": "spark",
    "requiredKeyword": "java"
  }
}
```

- `cron` 省略、为空或 null 时仅手动运行。支持五段（分、时、日、月、星期）或 Spring 六段（首位为秒）。时区为 Asia/Shanghai。无效表达式或无未来执行日期返回 400。重启不补跑离线期间的触发点，上次仍在执行的记录标为 `INTERRUPTED`。
- `boss` 按现有企业目录启动新一轮技术岗采集，搜索关键词必填，详情要求关键词选填。薪资可选 `不限`、`20-50K`、`50K以上`。Chrome 未连接、目录未就绪或仍有未结束任务时跳过，记录原因。
- 新建企业官网采集任务可传 `{"enabled":true,"definition":{"name":"官网早报","platform":"enterprise","cron":"0 9 * * *","companyIds":["meituan","bytedance"]}}`。企业 ID 为 1–30 个互不重复、已保存且支持采集的企业。无需传 city，不能混用 resumeId。执行时读取所选企业最新保存的链接，逐家采集全部页到企业 MySQL。存在未结束任务或链接失效时跳过，保留断点。可用企业岗位库的 `POST /stop` 和返回的 taskId 停止。
- `zhaopin`、`liepin` 和未传 companyIds 的旧版 `enterprise` 任务需要传入 city 和已上传的 `resumeId`，可设置 `salaryMin`（薪资上限最低值，默认 50K）及 `experience`（默认 8 年）。排除猎头、保留面议及未知薪资，模型解释关闭。各平台各自运行。企业联合搜索只查询企业官网。智联招聘目前仅支持上海。
- 单条任务返回 `id`、`definition`、`enabled`、`nextRunAt`、`runs`。最近 10 次执行按时间倒序，含 `platform`、`manual`、`startedAt`、`finishedAt` 和 `progress`。时间使用 ISO 8601。`progress` 含 `status`、`message`、`taskId`、`jobs`、`newJobs` 和 `pages`。BOSS 和企业官网采集统计已保存岗位、首次入库岗位和页数，简历匹配任务的 jobs 为匹配数，新增与页数不适用，置 0。
- 运行中的任务不可修改或删除，关闭的任务不可手动触发，同平台已有调度执行时手动触发返回 409。重复到点不并发，同平台其他计划冲突时记为 `SKIPPED`。状态还包括 `RUNNING`、`COMPLETED`、`PARTIAL`、`FAILED`、`INTERRUPTED` 和采集器的暂停、停止、登录或阻塞状态。任务进度按采集器真实结果更新，不能将请求已接受视为采集完成。

### 企业官网岗位库

以下路径以 `/api/enterprise/catalog` 为前缀。工作台只调用 Java 接口。采集无需简历、模型、BOSS 浏览器扩展或猎聘凭证。

| 方法 | 路径 | 参数和返回 |
| --- | --- | --- |
| GET | `/options` | 返回 `cities`、`categories` 和 `companies`，含官网 URL、适配状态 `supported`、类别来源 `categorySource`（FILTER 官网筛选、LIST 列表样本、null 未适配）、控件 `categoryMode`（checkbox、radio、tree、groups、search、fallback） |
| GET | `/categories` | 按企业及显示顺序返回 MySQL 已保存的 `companyId,id,name,parentId,codes,source,syncedAt`，不访问官网 |
| POST | `/categories/{company}/sync` | 同步单家公开类别，成功返回该企业选项。来源受限、空树或结构异常返回 502 并保留已保存选项。未适配返回 400 |
| GET | `/links` | 返回链接版本 `version`、已保存的 `items` 和已删除的企业 ID 数组 `removedCompanyIds`。初始版本为空字符串 |
| DELETE | `/companies/{id}?version=当前版本` | 删除目录中的企业和已保存链接，返回更新后的链接对象，保留 MySQL 岗位和类别 |
| POST | `/companies/{id}/restore?version=当前版本` | 恢复企业到可选目录，返回更新后的链接对象，需重新保存链接 |
| POST | `/links` | 例如 `{"city":"上海","categories":{"xiaohongshu":"技术","meituan":"产品"}}`，替换当前链接配置。每项包含 id、name、url、supported、city、category、listUrl |
| POST | `/preview` | 传 `listUrl`、`page`、`offset`。从第 1 页、偏移 0 开始，返回 jobs、sourceCount、sourceTotal、sourceIds、hasNext 和 nextOffset。只读预览 |
| POST | `/start` | 传 `version`、非空 `companyIds` 和 `batchSize`（每个企业每批页数，0 表示全部，最多 10000），返回任务状态 |
| GET | `/task` | 返回本轮任务、逐家 `entries` 和 pages、saved、added 计数。条目含链接快照、nextPage、offset、状态和消息 |
| POST | `/pause`、`/resume`、`/resume-all`、`/stop` | 传 `{"taskId":"当前任务 ID"}`。续采跳过已完成企业，保留原链接与页码。`resume` 沿用当前批次大小，`resume-all` 将本轮 `batchSize` 改为 0，继续至末页。遇到错误仍保留断点。停止后需要新开一轮 |
| GET | `/jobs` | 可指定 `date=YYYY-MM-DD`、`companyId`、`q`、`sort`、`offset` 和 `limit`（1–100，默认 30）。q 最多 100 字符，按不区分大小写的字面子串搜索标题、企业、城市、类别、HR、地址与描述。空白表示不限。items 和 total 包含全部筛选，companies 仅受关键词和日期影响，all 和 todayNew 为全库统计。日期使用 Asia/Shanghai 的首次入库日 |

`GET /jobs` 的 `sort` 支持 `POSTED_AT`（官网发布日期倒序，工作台默认）和 `FIRST_SEEN_AT`（首次入库时间倒序，省略参数时的接口默认值）。其他值返回 400。发布日期相同的岗位按首次入库时间倒序排列，缺失或无法解析的日期排在末尾。企业 ID 和岗位 ID 用于稳定分页。排序不改变首次入库日筛选或统计。

生成链接时，`categories` 的值可以是通用类别，也可传 `site:<id>`，例如 `{"city":"上海","categories":{"xiaohongshu":"site:tech"}}`。Java 只从指定企业的类别表解析名称、编号和筛选值，未知编号返回 400。官网链接的 `categoryId` 与 `codes` 会冻结该轮筛选参数。站点仅提供名称时使用本地稳定编号。

多选时在同一个 `site:` 后按逗号拼接类别 ID，例如 `{"city":"上海","categories":{"xiaohongshu":"site:tech,pro"}}`。每家最多 128 个选项。重复 ID、无效 ID、父子同时提交、单选站点传多个类别均返回 400。清除选择提交 `不限`。多选列表链接重复使用 `category`、`categoryId` 和 `codes` 参数，三列按官网顺序一一对应。预览支持最长 16384 个字符的列表链接，旧版单选链接继续可用。岗位本身的类别只写入该岗位披露的信息，不把多选的全部类别写入一条岗位。

任务状态包含 IDLE、RUNNING、PAUSING、PAUSED、STOPPING、STOPPED、BLOCKED、COMPLETED。配置过期、企业不存在、未适配、选项重复或任务冲突返回 409。无效链接或输入返回 400。独立 MySQL 不可用时返回 503，不会回退到 BOSS 岗位表。原 `/api/enterprise-searches` 和 `/api/resume-agent/searches` 保持兼容。
