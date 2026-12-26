# Job Agent Platform · 岗位采集与调度工作台

在本机维护两套岗位库。**BOSS 直聘**按企业采集职位，**企业联合搜索**按官网类别和城市跟踪岗位，**定时任务**复用两套采集器。页面关闭后，已启动的任务仍由 Java 服务管理。

[系统架构](#系统架构) · [快速启动](#快速启动) · [BOSS 直聘](#boss-直聘) · [企业联合搜索](#企业联合搜索) · [定时任务](#定时任务) · [源码走读](docs/architecture.md) · [接口文档](docs/api.md)

## 系统架构

![React 三个页面调用 Spring Boot。BOSS 采集器通过 WebSocket 连接 Chrome 扩展，官网采集器通过 HTTP 调用 FastAPI。Java 负责调度和持久化。](docs/diagrams/architecture.svg)

| 页面 | 采集或调度方式 | 数据归属 |
|---|---|---|
| [BOSS 直聘](#boss-直聘) | 已配对的 Chrome 扩展读取用户登录的官网页面 | H2 中的企业目录、查询链接、分页记录和岗位 |
| [企业联合搜索](#企业联合搜索) | Java 按企业逐页调用 Python 官网适配器 | H2 保存链接与任务快照，MySQL 保存岗位、分页回执和官网类别 |
| [定时任务](#定时任务) | Spring 在本机检查到期计划，按平台调用对应采集器 | H2 保存计划和运行历史，采集结果仍归对应岗位库 |

### 手动采集与定时执行

![手动操作直接启动页面对应的采集器。计划执行先检查平台是否空闲，再复用同一采集器并记录进度。](docs/diagrams/flow.svg)

**首次使用建议先手动跑通一家企业。** 确认岗位库能读到结果，再在定时任务中选择该平台。调度器不会代替用户登录，也不会补齐尚未配置的企业目录或链接。

## 快速启动

准备 Docker 和支持 `include` 的 Docker Compose，在仓库根目录启动本地服务。

```bash
git clone https://github.com/huazaizaiii/job-agent-platform.git
cd job-agent-platform
bash scripts/docker.sh
bash scripts/docker.sh ps
```

打开 [本机工作台](http://127.0.0.1:15173)。首次启动会配置 Nginx、Java API、Python 服务和 MySQL 8.4。下面的只读请求可以检查服务、任务状态和计划列表，不会启动采集。

```bash
base=http://127.0.0.1:15173/api
curl -s "$base/health"
curl -s "$base/boss/collector/browser"
curl -s "$base/enterprise/catalog/task"
curl -s "$base/schedules"
```

使用 `bash scripts/docker.sh stop` 停止服务并保留数据。本机开发可用 JDK 21、Python 3.11+ 和 Node.js 22.12+ 运行 `bash scripts/dev.sh`。开发模式访问 [5173 端口](http://127.0.0.1:5173)，企业库需另配 MySQL。两种模式共享 H2 文件，不能同时运行。详见[运行手册](docs/operations.md)。

## BOSS 直聘

[打开本机页面](http://127.0.0.1:15173/#boss) · [功能架构图](docs/diagrams/boss-architecture.svg) · [执行流程图](docs/diagrams/boss-flow.svg) · [源码与接口](docs/architecture.md#boss-直聘)

### 页面功能与组件

![查询企业、采集控制和岗位管理三个功能分别对应查询链接、Java 采集服务、目录读取和浏览器桥接。](docs/diagrams/boss-architecture.svg)

- **查询企业**　在 Chrome 加载[仓库内扩展](apps/web/public/boss-extension)，完成配对并登录官网。按公司规模分三批查询，每批读取当前页，保存核验后的企业查询链接。
- **采集岗位**　选择企业范围，设置城市、薪资、职位关键词及可选的详情关键词。采集范围决定读取哪些企业，岗位库中的筛选只影响已有记录的展示。
- **查看岗位**　按首次入库日期查看新增趋势，按企业、HR 或关键词筛选。默认展示摘要，按需补全详情。回收站支持批量恢复，恢复后保留首次入库日期。

### 从企业目录到岗位入库

![扩展返回页面后核验指纹和筛选条件。成功则在 H2 保存岗位和进度，继续读取下一页或下一家，受阻时保留断点。](docs/diagrams/boss-flow.svg)

Java 通过 `/api/boss/bridge` 与扩展双向通信。读取步骤不依赖 Python 官网适配器。遇到登录验证、异常页面或重复分页时，先检查官网状态和已保存的页码。**暂停**保留续采位置，**停止**结束本轮并保留已入库数据。详见[采集范围与续采](docs/operations.md#boss-采集范围与续采)。

## 企业联合搜索

[打开本机页面](http://127.0.0.1:15173/#enterprise) · [功能架构图](docs/diagrams/enterprise-architecture.svg) · [执行流程图](docs/diagrams/enterprise-flow.svg) · [源码与接口](docs/architecture.md#企业联合搜索)

### 官网链接、批次与岗位库

![企业联合搜索通过 Java 管理链接、任务和岗位，FastAPI 读取企业官网，H2 与 MySQL 各自保存任务和数据。](docs/diagrams/enterprise-architecture.svg)

1. 选择城市和企业类别，按需同步官网类别，生成并保存招聘链接。预览只读取一页，不写入岗位库。
2. 勾选已适配的企业，设置每家企业本批最多读取的页数。设为 `0` 表示读取至末页。启动时校验链接版本，过期后需要刷新重选。
3. 在岗位库按企业、日期和关键词查询。页面默认按官网发布日期排序，新增统计按首次入库日计算。两个日期可能不同。

### 逐页提交与断点恢复

![先查任务、企业和页码对应的 MySQL 回执。缺失时读取官网并提交岗位和回执，已有回执时直接恢复 H2 进度。](docs/diagrams/enterprise-flow.svg)

**如果 MySQL 已提交，Java 却在保存进度前退出怎么办？** 续采时先查该页回执，用其中的下一页偏移量恢复 H2 快照，避免重复请求和写入。单家官网读取失败会保留页码，其他企业可以继续。达到批次上限可按原大小续采，或选择继续至末页。

## 定时任务

[打开本机页面](http://127.0.0.1:15173/#schedules) · [功能架构图](docs/diagrams/schedule-architecture.svg) · [执行流程图](docs/diagrams/schedule-flow.svg) · [源码与接口](docs/architecture.md#定时任务)

### 计划与执行器

![计划编辑、运行控制和记录查询通过 ScheduleController 进入 ScheduleService。ScheduleRunner 复用采集器，计划和运行历史写入 H2。](docs/diagrams/schedule-architecture.svg)

| 配置项 | 执行规则 |
|---|---|
| 触发时间 | 仅手动、每天、工作日或自定义 Cron，按北京时间执行。例如 `0 9 * * MON-FRI` 表示工作日上午 9 点 |
| BOSS 直聘 | 先完成企业查询。执行时复用目录，要求已登录且扩展在线 |
| 企业联合搜索 | 计划保存选中的企业 ID，新一轮使用最新已保存的官网链接，按企业采至末页 |
| 历史与控制 | 每个计划最多保留 10 次运行记录。关闭开关只阻止后续触发，需要结束当前采集时使用停止操作 |

### 到期触发、互斥与恢复

![到期或手动运行先检查平台占用。空闲时先登记运行记录，再启动或恢复采集器。服务重启标记中断，保留可用断点。](docs/diagrams/schedule-flow.svg)

调度检查由 Java 服务执行，页面只轮询进度。同一平台已有计划运行时，手动触发会收到冲突提示，定时触发不会排队补跑。重启后计算下一次执行时间。**继续采集**沿用有效断点，**重新运行**从头开始。

## 代码与验证

| 入口 | 主要职责 |
|---|---|
| [React 页面](apps/web/src/features) · [Chrome 扩展](apps/web/public/boss-extension) | 页面状态、查询过滤、任务轮询与浏览器交互 |
| [Spring Boot](services/api/src/main/java/dev/jobagent) | API、执行器、事务、任务快照、两套岗位库 |
| [FastAPI 来源路由](services/agent/job_agent/routes/sources.py) · [浏览器辅助脚本](services/browser) | 企业官网类别、链接生成、页面读取和结果标准化 |
| [运行手册](docs/operations.md) · [架构与源码](docs/architecture.md) | 启动、操作、数据边界、异常恢复和测试入口 |

安装开发依赖后，在仓库根目录运行以下检查。外部官网可用性、账号登录和实际采集结果需要在授权环境单独确认。

```bash
(cd services/api && bash ../../scripts/mvn.sh -Dtest=BossCollectorTest,EnterpriseCatalogTest,ScheduleTest test)
(cd services/agent && .venv/bin/python -m pytest -q tests/test_enterprise_catalog.py)
(cd services/browser && node --test public-jobs.test.cjs test/boss-collector.test.cjs)
(cd apps/web && npm run build)
```

工作台面向本机单用户。请仅在获准的范围内使用，登录和验证由用户在官网完成。请勿提交账号凭据、浏览器会话和本地数据库。仓库暂未指定开源许可证。
