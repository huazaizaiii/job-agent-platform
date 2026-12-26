# 小红书招聘官网接入

工作台 → Java `/api` → Python 小红书适配器 → `https://job.xiaohongshu.com`。

这是招聘网站公开页面使用的内部只读接口，不是官方合作 API。当前实测列表、详情均无需登录；不读取 Cookie，不使用浏览器插件。网站规则或接口结构改变时明确报错，不用演示或历史岗位替代。真实投递未实现。

## 使用

启动 `bash scripts/dev.sh`，访问 http://127.0.0.1:5173 ，职位来源选择“小红书 · 官网社招”。输入 Java、数据开发、Agent 等关键词，城市上海，搜索后选择职位查看完整职责与任职资格，支持逐页查询。默认限定技术类社招。

选择该来源时 UI 会勾选“包含薪资未披露”，并展示说明。官网岗位没有薪资字段；未知不等于面议、不能证明达到50K。取消该选项可严格执行薪资条件，此时可能没有结果。官网第一方招聘发布是 recruiter_type=direct 的依据，不根据公司名称猜测。

## 官网接口与字段依据

从官网公开的 main.80912b7.js、733.51512ca.chunk.js、221.7d481b3.chunk.js 和 516.5c45a9d.chunk.js 核对接口、字段与分页方式，并实际请求验证。

- POST `/websiterecruit/position/pageQueryPosition`
- JSON：`recruitType: social`、`positionName: Java`、`workplaces: [3100字符串]`、`jobTypes: [tech字符串]`、`pageNum: 1`、`pageSize: 10`。
- 返回 `statusCode=200`、`data.list`、`data.total`，列表含 positionId、positionName、workplace、duty、qualification、recruitStatus。
- GET `/websiterecruit/position/queryPositionDetail?positionId=18987`，读取同一职位并校验返回 ID，保留职责与任职资格；不保存招聘联系人字段。
- 原始职位链接 `/social/position/{positionId}`。

已通过官网 aggEnumList 验证：上海3100、北京1100、杭州3301、深圳4403。薪资保持未知；仅从任职资格明确的“X年以上”提取最低年限，不将3–5年描述擅自转成排除更资深候选人的上限。

## 项目 API

POST `/api/searches`：`source=xiaohongshu`，通用 `page` 默认1，1–100；其余简历、城市、薪资、身份过滤沿用。

GET `/api/sources/xiaohongshu/jobs/{id}`：经 Java 代理 Python 读取当前官网详情。响应为统一 Job，完整正文在 description。

结果包含 source_page、has_more、source_total（官网过滤后的候选总数）、total_collected（当前页采集数）、source_fetched_at。当前页再按用户条件匹配，0条匹配不代表后续页没有岗位。无隐式批量翻页或失败重试。

## MCP

`services/mcp/server.mjs` 暴露 `xiaohongshu_search_jobs`、`xiaohongshu_job_detail` 两个只读工具。搜索工具使用注明的默认检索文本，不代表与用户真实简历的匹配结论；在工作台使用个人简历匹配。无投递工具。

## BOSS 移除

已移除 BOSS 来源选项、后端路由、WebSocket 服务、插件发布文件、Python 适配器及 MCP 工具。已有简历、搜索历史、草稿和导入记录没有删除。浏览器中旧插件另行停用；它不再属于项目运行依赖。

## 验证

2026-11-14 未登录请求：上海、Java、技术类社招，第1页返回10条、total=130；职位18987详情成功，含完整职责及任职资格。实时数量会变化。自动测试覆盖分页请求、薪资未知、详情ID一致性、错误无演示回退和旧来源禁用。实际 UI 已验收：上海“数据开发”返回4条，含特征&索引职位标题完整；点击显示完整职责与任职资格。“Java”返回官网总数130，第1、2页各10条，分页结果不同。严格排除薪资未披露时返回0条。Python12项、Java5项、MCP1项、前端构建与三层联通通过。
