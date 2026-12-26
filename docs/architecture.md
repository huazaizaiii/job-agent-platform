# 三个页面如何协作

[项目首页](../README.md) · [BOSS 直聘](#boss-直聘) · [企业联合搜索](#企业联合搜索) · [定时任务](#定时任务) · [接口](api.md) · [运行手册](operations.md)

![两条采集通道共用 Java 调度和任务管理。BOSS 使用浏览器扩展，企业官网使用 Python 适配器。](diagrams/architecture.svg)

## 模块与依赖方向

[App.tsx](../apps/web/src/app/App.tsx) 按地址中的 `#boss`、`#enterprise`、`#schedules` 切换页面。React 通过[同源 HTTP 客户端](../apps/web/src/shared/http.ts)请求 Java 的 `/api` 接口，[轮询器](../apps/web/src/shared/usePolling.ts)刷新任务状态。切换页面会卸载当前视图，Java 服务继续执行已启动的任务。BOSS 采集还需要配对的 Chrome 扩展保持在线。

| 组件 | 管理的状态 | 故障时从哪里检查 |
|---|---|---|
| [BOSS 采集器](../services/api/src/main/java/dev/jobagent/boss/BossCollectorService.java) | H2 中的企业、筛选组合、岗位、分组和任务进度 | 扩展连接状态、官网页面、已保存页码与指纹 |
| [企业官网采集器](../services/api/src/main/java/dev/jobagent/enterprise/EnterpriseCollector.java) | [Store](../services/api/src/main/java/dev/jobagent/storage/Store.java) 中的链接版本和任务快照，MySQL 中的类别、岗位和分页回执 | 先核对任务 ID、企业 ID、页码对应的回执，再检查快照进度 |
| [调度服务](../services/api/src/main/java/dev/jobagent/schedule/ScheduleService.java) | H2 中的计划、下次运行时间、执行历史与关联采集任务 ID | 先看计划本轮的运行记录，再查关联的采集任务 |

[手动与定时触发的共同路径](diagrams/flow.svg)中，调度服务只管理计划与运行记录。每种采集器决定如何读取页面、提交数据和恢复断点。下文的相对接口均基于各节给出的前缀。

## BOSS 直聘

[功能架构图](diagrams/boss-architecture.svg) · [执行流程图](diagrams/boss-flow.svg) · [页面入口](../apps/web/src/features/boss/BossPage.tsx) · [控制器](../services/api/src/main/java/dev/jobagent/boss/BossCollectorController.java) · [回归测试](../services/api/src/test/java/dev/jobagent/boss/BossCollectorTest.java)

接口前缀为 `/api/boss/collector`。扩展使用单独的 [WebSocket 入口](../services/api/src/main/java/dev/jobagent/boss/BossWebSocketConfig.java) `/api/boss/bridge`。

| 页面操作 | 请求 | 执行位置 |
|---|---|---|
| [查询企业](../apps/web/src/features/boss/CollectorControls.tsx) | `GET /browser`、`POST /start-batches` | 检查扩展状态，按规模分批读取企业目录并核验查询链接 |
| [选择企业](../apps/web/src/features/boss/CompanyScope.tsx) | `POST /configure`、`POST /resolve-links` | [BossCompanyQueries](../services/api/src/main/java/dev/jobagent/boss/BossCompanyQueries.java) 按企业和筛选组合查找链接，缺失时补查 |
| [采集控制](../apps/web/src/features/boss/useCatalog.ts) | `POST /start-jobs`、`/pause`、`/resume`、`/stop` | Java 按选定企业范围执行，逐页向扩展发送读取指令 |
| [新增趋势](../apps/web/src/features/boss/Trends.tsx)与[岗位管理](../apps/web/src/features/boss/JobManagement.tsx) | `GET /stats`、`GET /jobs`、`POST /jobs/delete`、`POST /jobs/restore` | [BossCatalogReader](../services/api/src/main/java/dev/jobagent/boss/BossCatalogReader.java) 查询本地岗位库。删除与恢复影响列表和统计 |

### 从一次点击追到一页数据

1. **查询企业**时，采集器先读取各批次当前页的企业，再按企业、类别、城市、薪资和职位关键词保存核验过的查询链接。详情关键词 `requiredKeyword` 在完整职位描述中核对。
2. **采集岗位**时，`BossCollectorService.run` 经 `companyStep → dispatchStep → readStep` 进入 [BossLiveBroker.request](../services/api/src/main/java/dev/jobagent/boss/BossLiveBroker.java)。Java 检查连接和扩展版本，[后台脚本](../apps/web/public/boss-extension/background.js)接收 `companyCollectStep`，[页面脚本](../apps/web/public/boss-extension/collector.js)读取官网结果。
3. **提交页面**前核对筛选条件、页码和页面指纹。正常页通过 `commit` 在 H2 事务中保存 `boss_collect_pages`、`boss_job_catalog` 和任务进度。登录验证、页面重复或分页证据不足时，检查任务提示后再续采，不能据此认定企业没有在招岗位。
4. **查看详情**时，`POST /jobs/{jobId}/detail` 优先使用已有完整详情。缺失时由扩展读取并校验岗位身份。[同岗分组](../services/api/src/main/java/dev/jobagent/boss/BossJobGroups.java)避免把合并记录重复计入列表和趋势。趋势统计最近 30 个自然日内（上海时间）首次入库的岗位，累计岗位库保留更早的数据。

## 企业联合搜索

[功能架构图](diagrams/enterprise-architecture.svg) · [执行流程图](diagrams/enterprise-flow.svg) · [页面入口](../apps/web/src/features/enterprise/Enterprise.tsx) · [控制器](../services/api/src/main/java/dev/jobagent/enterprise/EnterpriseCatalogController.java) · [回归测试](../services/api/src/test/java/dev/jobagent/enterprise/EnterpriseCatalogTest.java)

接口前缀为 `/api/enterprise/catalog`。[前端请求](../apps/web/src/features/enterprise/api.ts)到达 Java 后，由 [AgentClient](../services/api/src/main/java/dev/jobagent/search/AgentClient.java) 调用 [FastAPI 来源路由](../services/agent/job_agent/routes/sources.py)。Python 接口在服务内部使用。

| 页面操作 | 请求 | 执行位置 |
|---|---|---|
| [设置类别和链接](../apps/web/src/features/enterprise/LinkBuilder.tsx) | `GET /options`、`GET /categories`、`POST /categories/{company}/sync` | 选择项来自适配器，已保存的类别从 MySQL 读取。同步时由[类别适配器](../services/agent/job_agent/enterprise_categories.py)读取官网，Java 按企业替换类别 |
| 生成链接或预览 | `POST /links`、`POST /preview` | [企业注册表](../services/agent/job_agent/enterprise_catalog.py)校验企业、城市和类别。生成时在 H2 保存链接版本，预览只读取一页 |
| [开始和续采](../apps/web/src/features/enterprise/Collection.tsx) | `POST /start`、`/pause`、`/resume`、`/resume-all`、`/stop`，`GET /task` | 按企业记录页码和偏移量，批次上限对每家企业单独生效 |
| [岗位查询](../apps/web/src/features/enterprise/Jobs.tsx) | `GET /jobs` | [EnterpriseJobs](../services/api/src/main/java/dev/jobagent/enterprise/EnterpriseJobs.java) 在 MySQL 分页。页面默认按发布日期排序，新增量按首次入库日统计 |

### 为什么恢复任务时先查 MySQL

1. `EnterpriseCollector.start` 检查链接版本、企业 ID 和每家企业的页数上限。工作线程依次处理企业，读取下一页前先用 `任务 ID + 企业 ID + 页码` 查 `enterprise_job_pages`。
2. **没有回执**时，`AgentClient.catalogPage` 调用 `POST /enterprise/catalog/page`。Python 的 `fetch_page` 通过[官网适配器](../services/agent/job_agent/enterprise.py)读取列表。原始分页偏移量按来源返回的原始行数推进，筛选后剩余的岗位数量不能用来推算下一页。
3. `EnterpriseJobs` 在同一个 MySQL 事务内写入岗位和分页回执，岗位以 `company_id + external_id` 标识。随后 Java 更新 H2 快照。**已有回执**时直接使用回执更新进度，覆盖 MySQL 已提交、H2 快照尚未更新就退出的情况。两个数据库不需要分布式事务。
4. 单家企业受阻时保留其断点，继续其他企业。批次达到上限时暂停，`resume` 沿用上限，`resume-all` 将上限设为零并读至末页。续采跳过已完成或已移除的企业。重启时，停止中的任务转为已停止，其他仍在执行的任务转为暂停。

## 定时任务

[功能架构图](diagrams/schedule-architecture.svg) · [执行流程图](diagrams/schedule-flow.svg) · [页面入口](../apps/web/src/features/schedules/Schedules.tsx) · [控制器](../services/api/src/main/java/dev/jobagent/schedule/ScheduleController.java) · [回归测试](../services/api/src/test/java/dev/jobagent/schedule/ScheduleTest.java)

接口前缀为 `/api/schedules`。[编辑器](../apps/web/src/features/schedules/ScheduleEditor.tsx)组织时间和名称，[平台字段](../apps/web/src/features/schedules/PlatformFields.tsx)收集采集参数。[页面模型](../apps/web/src/features/schedules/model.ts)负责计划与表单的转换。

| 操作 | 请求 | 关键约束 |
|---|---|---|
| 查看、创建、编辑 | `GET`、`POST` 根路径，`POST /{id}` | 仅手动计划无自动触发时间。Cron 支持五段和六段，按 `Asia/Shanghai` 计算 |
| 启停、删除 | `POST /{id}/enabled`、`DELETE /{id}` | 禁用只影响后续触发，运行中的计划不能删除 |
| 立即运行、继续采集 | `POST /{id}/run`、`POST /{id}/resume` | 两者都要求计划已启用。续采请求要携带仍然有效的采集任务 ID |

### 从到期检查到执行历史

1. [ScheduleService.tick](../services/api/src/main/java/dev/jobagent/schedule/ScheduleService.java) 每次检查结束约一秒后再次检查。手动运行和到期触发都在同步区内判断同平台计划是否在运行。
2. 同平台计划忙时，手动触发返回 `409`。另一计划到期则记录 `SKIPPED`，同一计划仍在运行则不重复创建记录。自动触发会计算下一执行时间，不排队补跑。
3. 空闲时先将 `RUNNING` 记录写入 H2，再提交给四线程执行池。[ScheduleRunner](../services/api/src/main/java/dev/jobagent/schedule/ScheduleRunner.java) 调用对应采集器，采集器还会检查自身是否可启动，包括页面直接发起的未结束任务。
4. **BOSS 直聘**复用已完成的企业目录，按计划传入城市、薪资和关键词，仍依赖在线扩展。**企业联合搜索**按计划中的企业 ID 读取最新保存的链接，排除移除的企业，新一轮按每家企业采至末页执行。
5. 运行期间执行器定期读取采集进度并写回历史，每个计划最多保留十条记录，保留可用的续采断点。服务重启将未结束的运行标记为 `INTERRUPTED`，重新计算下次触发时间。列表返回 `resumeTaskId` 时，可手动继续对应采集任务。

## 维护与验证

[测试命令](../README.md#代码与验证)覆盖三类任务和浏览器读取。维护 BOSS 采集器时应一起验证提交、停止、重复页和续采，避免移动事务边界后出现进度领先于数据的情况。新增企业来源时需同步检查前端参数、Java 校验与 Python 注册表。[依赖测试](../services/agent/tests/test_architecture.py)检查 Python 模块间的循环引用。

[早期设计记录](design-history.md)保留项目演进背景，当前采集与调度行为以本页和对应测试为准。
