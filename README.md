# Job Agent Platform · 简历与岗位匹配工作台

把简历和岗位要求逐条对照，回答三个问题：哪些要求已有项目经历支撑，哪些只提到过关键词，哪些仍需人工确认？工作台支持保存搜索、导出 CSV 和创建投递草稿。**系统不会自动投递。**

[快速启动](#快速启动) · [架构设计](docs/architecture.md) · [评分规则](docs/matching.md) · [接口文档](docs/api.md) · [运行手册](docs/operations.md) · [迭代记录](docs/roadmap.md)

## 核心功能

- **简历规划**。解析 PDF、DOCX 和 TXT。根据简历原文提取技能、生成检索方向。按正文摘要和规划版本缓存分析结果，修改正文后重新计算。
- **多来源检索**。企业官网和招聘网站按来源独立显示状态。对部分来源设置请求次数、分页和耗时上限，遇到登录、限流或不可用时保留失败原因。
- **证据匹配**。先明确城市、薪资、年限和招聘者身份等约束。按核心技术、职责经历、岗位资历、业务领域和优先条件评分，区分“未体现”和“明确不满足”。
- **可选模型解释**。模型只补充匹配解释。程序校验输出格式，逐条确认简历和岗位引文来自原文。模型失败时保留规则结果。
- **任务与草稿**。按企业及页码保存采集进度，支持暂停和续采。按岗位去重草稿，最终提交由用户完成。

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

## 系统架构

```mermaid
flowchart LR
    Web["React / TypeScript"] -->|/api| API["Spring Boot"]
    API --> H2[("H2 简历、任务、草稿")]
    API --> DB[("MySQL 企业岗位")]
    API --> Agent["FastAPI"]
    Agent --> Plan["规划与来源适配"]
    Plan --> Rank["规则筛选与证据评分"]
    Rank --> Result["匹配结果"]
    Rank -. 可选 .-> LLM["模型解释与引文检查"]
    LLM --> Result
    Result --> API
```

### 关键设计

| 问题 | 实现 |
|---|---|
| 如何复用工作流？ | [LangGraph 搜索](services/agent/job_agent/workflow.py) 串联规划、检索、匹配三个节点。[简历驱动检索](services/agent/job_agent/resume_agent.py) 复用检索和排序逻辑，并按来源选择分页策略。 |
| 如何解释排序？ | [硬条件](services/agent/job_agent/matching.py) 与 [evidence_v2 评分](services/agent/job_agent/assessment.py) 分开。部分招聘网站先对去重候选评分，再应用硬条件，单独记录评分数和保留数。方向优先级只影响排序和保留范围。 |
| 模型能改分吗？ | [模型适配器](services/agent/job_agent/llm.py) 只接收简历与岗位描述。可选分析最多处理排序后的前两条。Pydantic 检查结构，原文比对检查引文，结论仍需人审。 |
| 如何处理部分失败？ | [批次检索](services/agent/job_agent/board_collection.py) 在后续页失败时标记结果不完整。第一轮来源失败不以演示岗位填充。Java 服务保存任务与历史。 |

## 项目结构与技术栈

| 路径 | 职责 |
|---|---|
| [apps/web](apps/web) | React、TypeScript、Vite，工作台和任务进度 |
| [services/api](services/api) | Java、Spring Boot、JDBC，业务 API、持久化、调度和草稿去重 |
| [services/agent](services/agent) | Python、FastAPI、LangGraph、Pydantic，来源适配、规则评分及可选模型解释 |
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

默认规则模式无需密钥。仅在允许向外部服务发送简历正文和岗位描述时，才为 Agent 进程配置 `LLM_CHAT_URL`、`LLM_API_KEY`、`LLM_MODEL` 并启用 `use_llm`。请勿提交真实简历、浏览器会话、数据库或密钥。工作台仅适合本机单用户使用。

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
