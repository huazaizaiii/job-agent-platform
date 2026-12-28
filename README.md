<h1 align="center">Job Agent Platform</h1>
<p align="center"><strong>从 BOSS 直聘和企业官网采集岗位，在本机跟踪新增、管理断点和安排定时任务。</strong></p>
<p align="center"><code>React</code>　<code>Spring Boot</code>　<code>Chrome 扩展</code>　<code>FastAPI</code>　<code>H2 / MySQL</code></p>

[快速启动](#快速启动) · [系统架构](#系统架构) · [BOSS 直聘](#boss-直聘) · [企业联合搜索](#企业联合搜索) · [定时任务](#定时任务) · [代码与验证](#代码与验证)

| 想完成的操作 | 从哪个页面开始 | 在哪里确认结果 |
|---|---|---|
| 按企业范围采集职位，按 HR 或日期查看新增 | [BOSS 直聘](#boss-直聘) | 本地岗位库、每日新增趋势和回收站 |
| 跟踪多家企业官网的职位，分批读取或续采 | [企业联合搜索](#企业联合搜索) | 企业岗位库、各企业已采页数和状态 |
| 工作日定时更新，查看某次任务为何跳过 | [定时任务](#定时任务) | 下次触发时间、运行历史和新增量 |

## 快速启动

准备 Git、Bash、OpenSSL、Docker 和支持 `include` 的 Docker Compose。默认使用本机 `15173`、`8080` 和 `13316` 端口。

```bash
git clone https://github.com/huazaizaiii/job-agent-platform.git
cd job-agent-platform
bash scripts/docker.sh
bash scripts/docker.sh ps
curl -fsS http://127.0.0.1:15173/api/health
```

健康检查返回 `"status":"ok"` 后，打开[本机工作台](http://127.0.0.1:15173)。首次体验建议先在[企业联合搜索](http://127.0.0.1:15173/#enterprise)选择一家已适配企业，生成招聘链接并预览一页。预览不写入岗位库。确认来源可用后再开始采集或创建计划。

<details>
<summary>检查扩展、任务与调度状态，或停止本地服务</summary>

以下查询只读，不会启动采集。

```bash
base=http://127.0.0.1:15173/api
curl -fsS "$base/boss/collector/browser"
curl -fsS "$base/enterprise/catalog/task"
curl -fsS "$base/schedules"
```

使用 `bash scripts/docker.sh stop` 停止服务并保留本地数据。开发模式使用 JDK 21、Python 3.11+ 和 Node.js 22.12+。两种模式共用 H2 文件，请勿同时运行。详见[运行手册](docs/operations.md)。

</details>

## 系统架构

React 只调用 Java 的 `/api`。Spring Boot 持有任务状态和数据库连接，分别通过 **WebSocket 驱动 Chrome 扩展**、通过 **HTTP 调用 Python 官网适配器**。定时任务复用这两条采集路径。

[![BOSS 通过配对扩展读取页面，企业官网通过 FastAPI 读取。调度器调用两套采集器，Java 负责 H2 和 MySQL 写入。](docs/diagrams/architecture.svg)](docs/diagrams/architecture.svg)

<details>
<summary>查看手动采集与定时执行的汇合流程</summary>

![页面直接启动平台采集器，定时计划先判断平台占用，再复用采集器并记录执行进度。](docs/diagrams/flow.svg)

关闭工作台标签页不会停止 Java 任务。调度依赖主机和 Java 服务持续运行，BOSS 通道还依赖已登录且扩展在线的 Chrome。

</details>

## BOSS 直聘

[打开页面](http://127.0.0.1:15173/#boss) · [功能架构](docs/diagrams/boss-architecture.svg) · [执行流程](docs/diagrams/boss-flow.svg) · [接口与源码](docs/architecture.md#boss-直聘)

**先查企业，再采岗位。** 在 `chrome://extensions` 开启开发者模式，加载[已解压的扩展目录](apps/web/public/boss-extension)，完成配对并自行登录官网。浏览已有岗位摘要时直接读取 H2。

1. 在「查询企业」设置城市、薪资和关键词。系统按规模分三批查询，每批读取当前页并保存核验过的查询链接。
2. 在「采集岗位」勾选目标企业。岗位库中的列表筛选只影响展示，采集范围以本轮勾选为准。
3. 在岗位库按首次入库日期查看新增，按企业、HR 或关键词筛选。可按需读取完整描述、合并查看同岗记录，或从回收站批量恢复。

<details>
<summary>功能架构 · 从 BossPage 到浏览器扩展和 H2</summary>

![企业查询、采集控制和岗位管理通过 BossCollectorController 分别调用链接管理、采集服务和目录查询模块。](docs/diagrams/boss-architecture.svg)

[页面状态](apps/web/src/features/boss/useCatalog.ts) · [采集服务](services/api/src/main/java/dev/jobagent/boss/BossCollectorService.java) · [浏览器桥接](services/api/src/main/java/dev/jobagent/boss/BossLiveBroker.java) · [页面读取](apps/web/public/boss-extension/collector.js)

</details>

### 从企业目录到岗位入库

[![按批查询企业后，扩展逐页读取岗位。校验通过才写入 H2，验证提示或重复页会保留断点。](docs/diagrams/boss-flow.svg)](docs/diagrams/boss-flow.svg)

遇到官网验证或重复页，先检查官网状态，再选择「继续本轮」或「单独续采」。**暂停**保留位置，**停止**结束本轮并保留已提交的岗位。[查看采集范围与续采规则](docs/operations.md#boss-采集范围与续采)

## 企业联合搜索

[打开页面](http://127.0.0.1:15173/#enterprise) · [功能架构](docs/diagrams/enterprise-architecture.svg) · [执行流程](docs/diagrams/enterprise-flow.svg) · [接口与源码](docs/architecture.md#企业联合搜索)

**每家企业独立记录进度。** 选择工作城市和职业类别，按需同步官网类别，生成并保存链接。启动时核对链接版本，版本过期需刷新后重选。

- 批次大小按每家企业计算。设为 `3` 时，每家本批最多读取三页。设为 `0` 时读至末页。
- 一家来源受阻时保留页码和原因，继续处理其他企业。续采会跳过已完成的企业。
- 列表默认按官网发布日期排序，新增量按首次入库日统计。今天入库的岗位可能上周就已发布。

<details>
<summary>功能架构 · 页面、Java 采集器、FastAPI 与两个数据库</summary>

![链接、批次、岗位查询进入企业控制器。Java 管理 H2 快照和 MySQL 数据，Python 处理来源差异。](docs/diagrams/enterprise-architecture.svg)

[链接配置](apps/web/src/features/enterprise/LinkBuilder.tsx) · [任务推进](services/api/src/main/java/dev/jobagent/enterprise/EnterpriseCollector.java) · [分页事务](services/api/src/main/java/dev/jobagent/enterprise/EnterpriseJobs.java) · [官网适配](services/agent/job_agent/enterprise_catalog.py)

</details>

### 逐页提交与断点恢复

[![查到回执就跳过官网请求，直接恢复 H2。没有回执时读取官网，将岗位与回执一起提交到 MySQL。](docs/diagrams/enterprise-flow.svg)](docs/diagrams/enterprise-flow.svg)

**例如第 4 页已写入 MySQL，但 H2 只记录到第 3 页。** 续采时，Java 先按任务 ID、企业 ID 和页码查第 4 页回执，取回下一页偏移量，再更新 H2。这样就不必重新请求或写入第 4 页。

## 定时任务

[打开页面](http://127.0.0.1:15173/#schedules) · [功能架构](docs/diagrams/schedule-architecture.svg) · [执行流程](docs/diagrams/schedule-flow.svg) · [接口与源码](docs/architecture.md#定时任务)

**工作日上午 9 点更新企业岗位库。** 创建计划，选择企业联合搜索，勾选企业，设为周一至周五 09:00，启用后核对下次执行时间。对应 Cron 为 `0 9 * * MON-FRI`，时区为 `Asia/Shanghai`。

| 来源 | 配置前提 | 新一轮如何运行 |
|---|---|---|
| BOSS 直聘 | 已完成企业查询，官网已登录且扩展在线 | 复用当前目录，按计划中的城市、薪资和关键词采集 |
| 企业联合搜索 | 已保存可用的官网链接 | 按所选企业 ID 取最新链接，排除已移除企业，逐家采至末页 |

<details>
<summary>功能架构 · 计划编辑、服务端调度和执行记录</summary>

![编辑器通过 ScheduleController 保存计划，ScheduleService 检查到期与互斥，ScheduleRunner 分发任务，H2 保存历史。](docs/diagrams/schedule-architecture.svg)

[编辑器](apps/web/src/features/schedules/ScheduleEditor.tsx) · [时间与互斥](services/api/src/main/java/dev/jobagent/schedule/ScheduleService.java) · [执行与恢复](services/api/src/main/java/dev/jobagent/schedule/ScheduleRunner.java)

</details>

### 到期、互斥与恢复

[![计划触发后先检查同平台任务，空闲时记录运行并调用采集器，重启后保留可用断点。](docs/diagrams/schedule-flow.svg)](docs/diagrams/schedule-flow.svg)

计划卡片最多保留 10 次运行记录。同平台已有计划执行时，手动触发返回冲突，定时触发不排队。服务离线期间错过的执行不会补跑。关闭开关只影响后续触发。需要沿用进度时选择「继续采集」，「重新运行」会从头开始。

## 代码与验证

安装[开发依赖](docs/operations.md)后，从仓库根目录运行以下检查。测试使用模拟页面或隔离数据，外部网站可用性需在授权环境另行确认。

```bash
(cd services/api && bash ../../scripts/mvn.sh -Dtest=BossCollectorTest,EnterpriseCatalogTest,ScheduleTest test)
(cd services/agent && .venv/bin/python -m pytest -q tests/test_enterprise_catalog.py)
(cd services/browser && node --test public-jobs.test.cjs test/boss-collector.test.cjs)
(cd apps/web && npm run build)
```

## 使用与贡献

工作台面向本机单用户。请仅在获准范围内使用，并自行完成官网登录和验证。反馈问题时请提供页面、操作步骤和脱敏后的任务状态。请勿提交账号、会话、配对信息或本地数据库。

[源码导航](docs/architecture.md) · [运行手册](docs/operations.md) · [提交问题](https://github.com/huazaizaiii/job-agent-platform/issues) · [维护者](https://github.com/huazaizaiii)

仓库暂未指定开源许可证。
