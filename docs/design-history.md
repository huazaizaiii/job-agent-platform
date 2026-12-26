# 早期设计记录

[返回当前架构](architecture.md)

以下记录保留决策当时的背景。当前系统使用 H2 保存计划与任务，并使用独立的 MySQL 保存企业官网岗位、分页回执和类别。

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
