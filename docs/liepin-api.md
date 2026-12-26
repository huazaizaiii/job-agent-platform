# 猎聘官方 API（只读搜索）

依据：[猎聘官方授权页](https://www.liepin.com/mcp/auth)链接的[官方 CLI](https://github.com/liepin-tech-2026/liepin-cil)。CLI 的 core/config.py、core/client.py、cli/job.py 定义固定主机 `https://open-agent.liepin.com`、`x-user-token` 头及 `POST /mcp/search-job`。UI 页码从1开始，发往猎聘的page从0开始；请求字段jobName/address/page。

在JobSpace选择“猎聘 · 官方API”，展开授权配置，点击官方授权页，登录获取Token后在本机密码输入框保存。每次搜索通过Java调用Python适配器，不打开官网、不需要扩展。先显示未评分岗位，再点击“按简历计算匹配度”，筛选变化仅本地重算。每页替换候选，不自动翻页。

凭证优先级：LIEPIN_USER_TOKEN环境变量、项目.local/liepin-auth.json、官方CLI配置目录liepin-cli/config.json。本机文件权限0600且.local被忽略；响应只返回是否配置，不返回Token。环境变量生效时禁止UI覆盖。官方说明有效期90天、重新生成会撤销旧Token；限流60次/分钟，本地最短间隔1.1秒且失败不重试。仅支持本地单用户，不适合公网部署。

## 验收范围

已基于官方源码实现请求契约，使用模拟传输验证请求和错误处理；尚无用户授权后的真实响应，实际岗位列表字段映射仍待验收。测试中的jobs列表仅为夹具，不能视为真实连接成功。遇到未知响应结构明确报错，不伪造URL、不使用演示或旧数据填充。当前识别jobs/list/jobList/records容器及常见字段，只有返回的官网职位链接通过验证才接受。详情依赖搜索返回描述；没有描述时仅列表摘要，不声称完整JD。

凭证配置不代表已验证有效。搜索失败显示实际状态并保留上次读取时间，不自动回退浏览器。为避免混入来源，Java不再接受猎聘浏览器快照。旧扩展可保留，不影响BOSS和智联。

## 接口

GET /api/liepin/auth → {configured,message}
POST /api/liepin/auth，body {token} → {configured,message}（保存不验证）
POST /api/liepin/search，body {query,city,page} → 当前候选元数据，随后复用 /api/platform-sync/liepin/jobs、/match、/save。

无凭证/失效409，限流429，网络/结构错误502。此适配器不调用投递或简历修改接口。

智联仍为浏览器同步。Network面板中内部请求需要单独验证登录/签名依赖；尚无可验证的后端搜索API，不能把猎聘官方授权机制套用到智联。
