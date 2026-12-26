# 架构与决策依据

[项目首页](../README.md) · [接口](api.md) · [运行手册](operations.md)

## 当前请求路径

![工作台和 Java API、Python Agent、H2 与 MySQL 的关系](diagrams/architecture.svg)

[单次搜索与简历批次对照图](diagrams/flow.svg) 展示两条不同的调用路径。Java 是前端唯一的业务入口，内部 FastAPI 的路径没有 `/api` 前缀。

| 场景 | Java 入口与状态归属 | Python 执行路径 |
|---|---|---|
| 单次搜索 | [ApiController](../services/api/src/main/java/dev/jobagent/web/ApiController.java) → [SearchService.search](../services/api/src/main/java/dev/jobagent/search/SearchService.java) | `POST /search` → [workflow.py](../services/agent/job_agent/workflow.py) 中的 LangGraph。完成排序后才可追加模型解释 |
| 简历批次 | [EnterpriseSearchService.startAuto](../services/api/src/main/java/dev/jobagent/search/EnterpriseSearchService.java) 分发请求，`SearchService.searchAuto` 保存各来源结果 | `POST /resume-agent/search` → [resume_agent.py](../services/agent/job_agent/resume_agent.py)。复用匹配函数，强制关闭模型解释，不执行整张单次搜索图 |
| 企业目录采集 | [EnterpriseCollector](../services/api/src/main/java/dev/jobagent/enterprise/EnterpriseCollector.java) 在主库保存链接和任务快照，[EnterpriseJobs](../services/api/src/main/java/dev/jobagent/enterprise/EnterpriseJobs.java) 将岗位、分页与类别写入独立 MySQL | [enterprise_catalog.py](../services/agent/job_agent/enterprise_catalog.py) 根据企业注册表读取页面 |
| BOSS 岗位库 | [扩展](../apps/web/public/boss-extension) 经 WebSocket 连接 [Java 桥接入口](../services/api/src/main/java/dev/jobagent/boss/BossWebSocketConfig.java)，任务与岗位由 Java 持有 | 不依赖 LangGraph 搜索图，外部登录由用户完成 |

## 模块与依赖方向

仓库按运行单元分为工作台、业务 API、Agent 和辅助工具。前端按功能归档，Java 在 [dev.jobagent 根包](../services/api/src/main/java/dev/jobagent/JobApiApplication.java) 下按业务组织，符合 [Spring Boot 的根包建议](https://docs.spring.io/spring-boot/reference/using/structuring-your-code.html)。Python 包与测试并列，拥有独立的 [pyproject.toml](../services/agent/pyproject.toml)。

**企业来源适配。** [路由](../services/agent/job_agent/routes/sources.py) 将固定验证查询 `probe_company` 传给 [CareerSessions.verify](../services/agent/job_agent/enterprise_sessions.py)。会话层只负责并发保护和状态变更，不再反向导入连接器。[浏览器适配](../services/agent/job_agent/baidu_browser.py) 与连接器共同依赖 [EnterpriseError](../services/agent/job_agent/enterprise_errors.py)。[依赖检查](../services/agent/tests/test_architecture.py) 扫描函数内的延迟导入，防止循环再次出现。

**维护重点。** [BossCollectorService](../services/api/src/main/java/dev/jobagent/boss/BossCollectorService.java) 同时管理任务状态、浏览器步骤和页面持久化。后续可优先提取页面写入逻辑，并保留现有同步与事务边界。拆分前用 [BossCollectorTest](../services/api/src/test/java/dev/jobagent/boss/BossCollectorTest.java) 验证停止、续采和重复提交行为。新增来源也应集中维护 Java 的来源校验、Python 路由与前端类型之间的契约。

| 层次 | 入口与模块 | 职责 |
| --- | --- | --- |
| React | `apps/web/src/main.tsx`、`app/` | 挂载应用，提供导航和跨页面简历、匹配条件、草稿状态 |
| 业务页面 | `features/boss`、`features/search`、`features/resume` | 分别管理岗位库、来源查询与结果、简历编辑与方向分析 |
| 前端基础设施 | `shared/http.ts`、`shared/usePolling.ts`、`styles/` | 统一同源请求、错误和超时，串行轮询，提供基础样式与页面样式 |
| Java | `services/api/src/main/java/dev/jobagent/` | 拥有任务生命周期、数据库读写、简历快照、搜索结果和草稿幂等 |
| Python | `services/agent/job_agent/main.py`、`routes/` | 组装应用和异常处理，按搜索、来源、快照分派内部请求。匹配继续交给规则与评估模块 |

### 岗位库的数据一致性

1. `BossCatalogSchema` 在任务恢复前建表、回填旧记录并建立分组。沿用原数据库与迁移标记。
2. `BossCollectorService` 负责状态转换、采集步骤和事务。写入与读取继续在同一服务的同步边界内执行。
3. `BossJobGroups` 维护同岗合并。列表、企业岗位数和每日新增都只计算主记录，HR 缺失时按官网岗位 ID 处理。
4. `BossCatalogReader` 按企业分组统计岗位数。趋势限于上海时间最近 30 个自然日，含今天。日期筛选使用左闭右开区间，企业分布在分页之前计算。累计岗位保留更早记录。
5. 工作台只请求 Java 的 `/api`。切换日期、企业、分页时取消旧列表请求。切换来源会卸载对应页面，Java 持有的采集任务独立运行。

### 变更约束

修改公开接口时同步前端类型、[接口说明](api.md)和边界测试。三层联调通过 `scripts/smoke.py` 验证。页面交互可用 `scripts/check-ui.cjs` 验证，详见[工作台设计](ui-design.md)。

## 早期设计记录

以下记录保留决策当时的背景。当前持久化使用 JDBC 和本机 H2，匹配采用 evidence_v2，BOSS 工作台使用 Chrome 企业岗位采集。

## ADR-001：保留三层，暂不拆微服务

沿用已讨论的 React + Java + Python 结构，复用 Java 业务开发能力，并让 LangGraph 实验独立迭代。先只有一个业务 API 与一个 Agent 服务。前端不直接访问 Agent，避免将来绕过业务权限。

代价是需要三个进程；提供 Compose 统一启动。后续先扩展各服务内部模块，不因为功能增加而立即拆服务。

## ADR-002：确定性规则优先，模型能力后接

城市、薪资、经验、猎头过滤与重复投递是程序规则。第一版匹配分等于技能覆盖率，并提供简历原文证据。不会将分数解释为录用概率。

下一版模型可以替换 `plan` 的关键词生成和匹配解释，但必须使用结构化输出；硬过滤保留在模型之外。模型不能把简历中不存在的经验写入投递资料。

## ADR-003：平台能力显式声明

`RecruitmentConnector.search()` 是第一版可运行接口。Demo、Greenhouse 和 BOSS 会话连接器实现它。BOSS 标记 `requires_browser_session`，实际可用性取决于浏览器通道与平台响应。

真实来源逐个核实接入条件：授权 API 优先；适用时提供用户授权的浏览器操作。遇到登录／验证返回 `NEEDS_USER_ACTION`，不绕过验证。真实接入后补充详情、分页、配额、原始快照、抓取时间和关闭状态。

MCP 不是第一版依赖。先用内部接口实现稳定的业务工具；需要对外提供工具时再增加 MCP 服务，不将网页适配逻辑混入编排图。

## ADR-004：内存起步，明确数据库迁移路径

第一版没有 PostgreSQL、Redis、Kafka，以降低启动成本。业务 Map 集中在 SearchService 与 DraftService，后续提取 Repository 并迁移 PostgreSQL。

建议未来表：`users`、`resumes`、`resume_versions`、`search_runs`、`source_jobs`、`canonical_jobs`、`job_matches`、`application_plans`、`application_events`。草稿唯一约束应是用户＋平台账号＋平台岗位身份，而非简历版本；跨平台去重保留各来源记录。

当前演示固定一个用户，使用岗位 ID 原子去重。简历版本只是搜索级标识；真实投递前需要保存不可变的简历内容、表单答案与授权范围。

## ADR-005：投递草稿与真实提交分离

第一版只有 `DRAFT_ONLY`。不存在 submit 接口，不会调用第三方平台。后续增加 PREPARED、AUTHORIZED、SUBMITTING、SUBMITTED、NEEDS_USER_ACTION、UNKNOWN、FAILED 等状态。

LangGraph 检查点只解决编排恢复，不保证第三方只收到一次申请。真实提交超时必须进入 UNKNOWN，核验平台回执后决定是否重试；不能自动重复点击提交。

## ADR-006：稳定接口优先于框架耦合

公共接口 `/api` 由 Java 拥有，Python 内部接口由 Pydantic 提供 OpenAPI。前端类型与接口示例暂手工维护；接口增加时引入契约生成或契约检查。分页、历史查询、任务队列与 SSE 在需要长任务后添加。

## 依据

- [LangGraph Overview](https://docs.langchain.com/oss/python/langgraph/overview)：将确定性步骤与模型步骤放在同一图中；状态、持久化、人工介入适用于后续搜索／投递编排。当前只使用 StateGraph，不声称具备持久化恢复。
- [LangGraph Quickstart](https://docs.langchain.com/oss/python/langgraph/quickstart)：START、END、节点与边的官方基本用法。
- [Spring Boot](https://spring.io/projects/spring-boot/)：独立业务 HTTP 服务。固定 3.5.7 为已确认可获取的构建基线，不声称是最新版本；升级单独验证。
- [FastAPI Tutorial](https://fastapi.tiangolo.com/tutorial/)：Pydantic 请求校验与 OpenAPI，适用于内部服务契约。
- [Vite Guide](https://vite.dev/guide/)：React 开发服务器与生产构建。
- [MCP Introduction](https://modelcontextprotocol.io/docs/getting-started/intro)：工具与数据连接标准，作为后续外部工具接口的可选层。

以上资料核对日期：2026-11-14。框架提供基础能力，平台适配、数据质量、授权和投递一致性由应用实现。


## v0.2 增量决策（替代 ADR-004 的内存实现）

Java 使用 JDBC Store 存储不可变 JSON 文档，默认 H2 文件库，便于本地单用户启动；通过 DATABASE_URL / DATABASE_USER / DATABASE_PASSWORD 可配置 PostgreSQL。PostgreSQL 驱动已加入，但本次未实测 PostgreSQL。该临时文档表后续应拆为有迁移版本和外键的领域表。

上传保存原文件（Base64）和提取文本；每次搜索另存不可变文本快照，草稿关联该快照。文件仅本地数据库保存，GET 列表不返回原文件字节。没有OCR，也没有文本编辑版本关系或自动删除功能。

真实来源采用 [Greenhouse 官方公开 Job Board GET API](https://docs.greenhouse.io/job-board.html)，取得完整描述及原始链接。招聘者身份、薪资和结构化年限保持未知；不得把未知当作面议。BOSS 后续接入使用本机 Chrome 插件的 WebSocket 通道，详细边界见 [BOSS说明](boss-connection.md)。

可选模型只生成匹配解释，不修改硬过滤和规则分；最多分析前2条，每次5秒超时，验证简历及JD逐字引文，失败明确回退。引文正确不等于结论正确，UI仍供人工审阅。模型端点只由服务端环境配置。

## 当前小红书适配
Python XiaohongshuConnector 直接读取招聘官网公开只读接口；Java 管理搜索快照，并代理职位详情。UI 只调用 Java /api。页面提供完整职责与资格，无需插件、Cookie 或账号会话。MCP 复用这两个只读能力。接口与来源不支持时明确失败，不自动替换来源。

## 匹配引擎 v2
Python assessment.py 拥有版本化的要求评估与评分；skill_taxonomy.py 管理显式别名。硬条件仍由 matching.eligible 裁决。UI展示综合分、独立技能覆盖、依据充分度和可展开证据。可选模型只补充解释，不能改变确定性评分。详见 [匹配说明](matching.md)。

## 本地调度

Java 的 `schedule` 包使用现有 Store 保存任务配置、下次触发时间和最近十次执行记录。调度检查与执行分离。同一平台最多一个调度任务在执行，四个平台共用一个固定大小的执行池。服务重启会标记中断并重新计算未来触发时间。停用任务只阻止后续执行。

`ScheduleRunner` 使用现有 BOSS 采集器、企业官网批次和简历搜索服务。企业官网批次单独执行，避免重复启动智联和猎聘。结果仍归属岗位库或搜索历史。任务配置只引用上传简历 ID。前端通过 Java 接口轮询进度，不在浏览器中设置执行计时器。

## 企业官网岗位库

React 的 `features/enterprise` 负责链接配置、列表预览和任务控制。Java 的 `enterprise` 包在主 Store 保存链接版本与任务快照，独立 MySQL 连接池按页提交官网岗位和分页记录。岗位表主键为企业 ID、官网岗位 ID。分页表按任务、企业、页码记录游标和页面指纹，防止重复翻页。重启后可根据已提交的分页记录恢复快照，不重新写入同一页。

Python 的 `enterprise_catalog.py` 限制链接只能引用注册表内的企业、城市和职业类别。它复用 `enterprise.py` 的官网适配器读取列表，按实际响应分页并应用确定性筛选。外部地址不会由用户输入直接拼接到网络请求中。

`enterprise_categories.py` 处理各站分类结构和筛选编号。Java 按企业事务更新 MySQL 的 `enterprise_job_categories`，保存链接时将编号及参数写入链接快照。工作台加载下拉项时只访问 Java 存储接口。
