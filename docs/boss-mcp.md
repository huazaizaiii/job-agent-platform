# JobSpace自有BOSS MCP

services/boss-mcp使用官方@modelcontextprotocol/sdk 1.32.2，通过stdio提供工具。它复用本机Java/API和Chrome扩展，不启动第三方MCP、不导出Cookie、不接受任意URL或执行任意工具。

启动平台后，在MCP客户端中配置services/boss-mcp/mcp-config.example.json；command=node需要Node22.13以上，推荐项目使用的Node24。手工启动命令node services/boss-mcp/server.mjs。stdout仅用于MCP消息，日志和Node提示走stderr。stdio服务等待客户端输入是正常现象。

## 工具（0.11.0 扩展）
- boss_status：通道状态，connected不等于官网查询成功。
- boss_search_jobs：keyword、city、page=1、save=true。默认返回 received、query、pageId、coverage 等摘要。传 includeJobs=true 额外返回精简 jobs 数组。实时搜索，默认将页面记录和岗位写SQLite。明确CURRENT_PAGE_ONLY，未验证全部分页。不支持page=2，不伪装成末页。
- boss_job_detail：jobId，读取完整职责/资格，可能导航浏览器当前职位标签页。
- boss_company_page：save=true，读取当前打开公司目录/公司页公开链接，默认返回 companyCount 和 jobCount，传 includeLinks=true 返回链接列表；不是目录自动遍历，也未实现技术/上海/50K筛选验证。
- boss_saved_jobs：offset、limit（最多100），读取本地岗位，标记 live=false 和采集时间。列表只保留岗位 ID、标题、企业、城市、薪资文字和经验，不返回图片、原始网页文本或简历。无法解析的私有字体薪资显示待核验。

数据库默认.local/boss-mcp.sqlite，文件权限0600，pages保存逐次成功采集快照，jobs按职位ID更新去重。事务写入；官网失败不写成功页，不回退缓存。可在工作台点击“导入本机 MCP 历史”将这些岗位按原始日期合并到 H2。公司快照仅含当前页链接，不等于完整JD。没有全站采集承诺。

配置：JOBSPACE_API_URL仅允许http://127.0.0.1:端口或http://localhost:端口，不含路径或凭证；JOBSPACE_BOSS_DB指定本地数据库位置。密码、Cookie、令牌和任意网页地址不能作为工具参数。

只读指官网不发送聊天、不投递、不修改简历；工具可能导航官网页面并写本地数据库。默认Java/上海查询，支持城市以现有Java连接器为准。

测试：cd services/boss-mcp && npm test。官方MCP Client验收initialize、tools/list、tools/call；验证参数拒绝、事务、去重、字段白名单、失败不回退。真实验收node services/boss-mcp/verify-live.mjs；只查询公共岗位，成功默认保存本机。

实现参考两项第三方项目的分层思路，未直接执行其浏览器指纹修改、投递、聊天或定时功能。

## 2026-12-05真实验收

官方MCP Client经stdio连接自建服务：5个工具可发现，boss_status确认扩展在线；Java/上海真实搜索取得15条岗位，写入SQLite并通过boss_saved_jobs复查15条去重记录。公司当前页保存12个公司链接、28个职位链接；这些是当前页公开链接，不是12家完整采集结果。实际职位详情取得745字符正文。协议/参数/数据库测试5项、Python88项、Java18项、前端构建和三层smoke通过。没有聊天或投递。

真实验收不代表全量分页或50K筛选已实现；官网岗位随时间变化。MCP可独立运行，业务UI仍通过Java/API与扩展查询，目前不直接调用MCP或展示其SQLite历史。
