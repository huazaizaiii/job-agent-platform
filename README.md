# Job Agent Platform · 简历与岗位匹配工作台

把岗位要求与简历原文逐条对照，区分已有实践、仅提及关键词和缺少依据的要求。可保存历史、导出 CSV、生成投递草稿。**工作台仅供本机单用户使用，投递由用户完成。**

[快速启动](#快速启动) · [模拟搜索](#用虚构数据验证一次搜索) · [检索流程](#检索流程) · [接口文档](docs/api.md) · [运行手册](docs/operations.md) · [迭代记录](docs/roadmap.md)

## 系统架构

![工作台通过 Java API 管理任务，Python 负责规划和匹配。H2 保存主业务状态，MySQL 保存企业官网岗位。](docs/diagrams/architecture.svg)

**Java 管理任务与数据，Python 负责检索与评分。** React 工作台只访问 Java 的 `/api`。浏览器扩展通过本机通道配对，MCP 工具按需启动。图中虚线代表可选的外部访问，使用虚构数据演示时无需登录招聘网站。

- **简历与任务**。支持 PDF、DOCX 和 TXT。[简历服务](services/api/src/main/java/dev/jobagent/resume/ResumeService.java) 保存版本，[搜索服务](services/api/src/main/java/dev/jobagent/search/SearchService.java) 保存本次文本快照与结果。
- **企业岗位库**。[采集任务](services/api/src/main/java/dev/jobagent/enterprise/EnterpriseCollector.java) 按企业和页码续采。任务状态保存在主库，[企业岗位库](services/api/src/main/java/dev/jobagent/enterprise/EnterpriseJobs.java) 使用独立 MySQL 连接池保存岗位、分页记录和类别。
- **投递边界**。[DraftService](services/api/src/main/java/dev/jobagent/application/DraftService.java) 校验岗位属于本次搜索，按岗位 ID 跨搜索去重。状态固定为 `DRAFT_ONLY`。

[模块依赖与维护边界](docs/architecture.md#模块与依赖方向) · [来源接入状态](docs/enterprise-search.md)

## 快速启动

安装 Docker 和支持 `include` 的 Docker Compose。在独立的本机环境中运行以下命令。

```bash
git clone https://github.com/huazaizaiii/job-agent-platform.git
cd job-agent-platform
bash scripts/docker.sh
```

打开 [工作台](http://127.0.0.1:15173)。首次启动会配置 MySQL 8.4、Java API、Python Agent 和 Nginx。首页为 BOSS 岗位库，新库可能为空。用下方演示验证搜索，无需平台账号和模型密钥。用 `bash scripts/docker.sh stop` 停止服务并保留数据。

也可以准备 JDK 21、Python 3.11+ 和 Node.js 22.12+，在仓库根目录运行 `bash scripts/dev.sh`，访问 [开发页面](http://127.0.0.1:5173)。两种模式共用本地 H2 文件，不能同时启动。独立企业岗位库需要另行配置 MySQL，详见[运行手册](docs/operations.md)。

## 用虚构数据验证一次搜索

```bash
curl -s http://127.0.0.1:15173/api/searches \
  -H 'Content-Type: application/json' \
  -d '{
    "resume_text":"Java 后端开发八年，使用 Spark、SQL、Flink、Kafka、Airflow 建设数据平台。",
    "keywords":[], "city":"上海", "salary_upper_min_k":50,
    "include_negotiable":true, "exclude_agencies":true,
    "exclude_unknown_recruiters":true, "experience_years":8
  }'
```

开发模式把端口改为 5173。上例使用默认演示来源，返回 `mode=demo_rules` 和 4 条虚构岗位。薪资上限恰好 50K 的岗位符合门槛，面议由开关单独控制。打开 `result.matches[].requirements` 查看单项依据，`result.trace` 查看执行步骤。演示搜索会写入本地历史。

## 检索流程

![单次搜索使用 LangGraph，可选模型解释。自动批次按来源并发调度，复用评分逻辑并关闭模型。](docs/diagrams/flow.svg)

| 路径 | 入口与执行方式 | 失败时的行为 |
|---|---|---|
| 单次搜索 | [LangGraph](services/agent/job_agent/workflow.py) 串联规划、检索、匹配。可选模型仅补充排序后的前两条。 | [模型适配器](services/agent/job_agent/llm.py) 校验结构并逐条比对原文，失败时保留规则解释，不改变分数。 |
| 简历驱动批次 | [Java 调度](services/api/src/main/java/dev/jobagent/search/EnterpriseSearchService.java) 按来源分发。[Python](services/agent/job_agent/resume_agent.py) 按简历正文与规划版本缓存检索方向，复用匹配逻辑，显式关闭模型。 | 各来源独立记录状态。[招聘网站分页](services/agent/job_agent/board_collection.py) 在后续页失败时标记结果不完整，首轮失败不会填充演示数据。 |

**评分依据**来自[硬条件](services/agent/job_agent/matching.py)和[五维证据评估](services/agent/job_agent/assessment.py)。技能、职责、资历、领域、优先条件分别评估。智联和猎聘的自动检索先对去重候选评分，再应用硬条件，因此评分数可能大于保留数。详见[评分规则](docs/matching.md)。

## 项目结构与技术栈

| 路径 | 职责 |
|---|---|
| [apps/web](apps/web) | React、TypeScript、Vite，工作台和任务进度 |
| [services/api](services/api) | Java、Spring Boot、JDBC，业务 API、持久化、调度和草稿去重 |
| [services/agent](services/agent) | Python、FastAPI、LangGraph、Pydantic，来源适配、规则评分及可选模型解释 |
| [services/browser](services/browser) / [浏览器扩展](apps/web/public/boss-extension) | 按来源使用的浏览器辅助脚本和用户配对扩展，运行环境与服务端分开 |
| [services/mcp](services/mcp) / [services/boss-mcp](services/boss-mcp) | 独立的只读 MCP 工具，按来源配置 |
| [scripts](scripts) / [docs](docs) | 开发、部署、验证脚本与设计记录 |

## API 与配置

| 接口 | 用途 |
|---|---|
| `GET /api/health` | 检查业务 API |
| `POST /api/searches` | 执行单次搜索 |
| `POST /api/resume-agent/plan` | 生成检索方向和关键词 |
| `POST /api/resume-agent/searches` | 发起多来源批次，查看[检索范围](docs/resume-agent.md) |
| `GET /api/searches/{id}/export.csv` | 导出历史结果 |
| `POST /api/applications/drafts` | 创建草稿，状态为 `DRAFT_ONLY` |

默认规则模式无需密钥。仅在允许向外部服务发送简历正文和岗位描述时，才为 Agent 进程配置 `LLM_CHAT_URL`、`LLM_API_KEY`、`LLM_MODEL` 并在单次搜索中启用 `use_llm`。请勿提交真实简历、浏览器会话、数据库或密钥。工作台仅适合本机单用户使用。

## 测试与验证

在开发环境装好依赖后，从仓库根目录执行。三层联调需要先启动工作台，建议使用独立测试库。

```bash
(cd services/agent && .venv/bin/python -m pytest -q)
(cd services/api && bash ../../scripts/mvn.sh test)
(cd apps/web && npm run build)
python3 scripts/smoke.py  # Docker 模式使用 SMOKE_PORT=15173
```

[三层测试](scripts/smoke.py) 通过前端代理调用 Java 和 Python 服务，检查演示搜索、重复保存草稿、历史读取和 CSV 行数。测试不会向招聘平台投递。自动化用例无法证明外部站点持续可用或评分能预测录用率。

## 使用边界与参与开发

招聘平台可能要求登录、授权或人工验证。请在获准的范围内使用，薪资未披露、身份未知、猎头分别处理。后续重点是来源契约测试和匹配误差分析。提交变更请使用合成样例，修改接口时同步前端类型、接口文档和边界测试。仓库暂未指定开源许可证。
