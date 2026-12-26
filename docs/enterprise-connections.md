# 企业官网账号连接

公开岗位无需登录。本机开发模式下，打开「企业联合搜索 → 企业招聘链接 → 企业账号连接」，展开后才读取连接状态。Docker 部署没有交互式 Chrome 登录窗口，页面隐藏该入口。

1. 点击登录官网，打开JobSpace专用Chrome中的该企业页面；用户在官网输入账号、完成验证码。再次点击只聚焦已有标签页，不刷新登录流程。
2. 返回平台点击验证查询。验证仅使用通用Java关键词和上海，不读取简历。只有列表和所需详情实际读取成功才标记VERIFIED；合法空列表可通过验证并显示0条。
3. 点击搜索职位继续按所选简历查询。已打开的企业连接会复用同一个浏览器上下文中的正常会话。同一企业后续遇到登录要求或访问限制，状态会更新，不永久保留“已通过”。
4. 关闭连接会关闭该企业标签页，停止会话传输；保留本机浏览器中的登录数据。不是官网退出登录，也不撤销官方授权。浏览器和服务重启后需要重新打开并验证。

## 实现

- Python enterprise_sessions.py通过单线程和私有stdin/stdout管道管理services/browser中的playwright-core及本机Google Chrome。Node依赖由dev.sh安装；不额外下载浏览器。浏览器不复制用户现有Chrome资料，独立资料位于项目.local/enterprise-browser，目录权限0700，.local已被gitignore忽略。
- 密码/验证码由用户在官网填写；不接受、返回或打印Cookie、storageState、密码或令牌。连接API只接收已配置企业ID与固定操作。
- 会话请求仅允许注册企业自身HTTPS主机，禁自动重定向。浏览器自动维护Cookie，不将凭证导入httpx。跨域接口和未打开连接使用现有公开连接器。
- 只复用浏览器Cookie会话，不自动提取localStorage令牌，不生成网站请求签名，不自动操作验证码。没有正式OAuth协议的平台称“登录官网”，不能称官方API授权。
- 小红书沿用独立公开连接器；米哈游使用另一个公开API域名；两者验证查询通过不代表检测到了账号登录。
- 京东和阿里接口尚未完成适配。京东登录页能访问仍不会被报告为岗位接口已接通；阿里仍NOT_CONNECTED。其它HTTP405/429或no-auth按真实结果显示，登录按钮不保证解除这些限制。

## API

所有UI请求经过Java/api代理：

- GET /api/enterprise-connections：14家当前连接状态。
- POST /api/enterprise-connections/{id}/open：打开或聚焦登录页。
- POST /api/enterprise-connections/{id}/verify：使用通用关键词执行实际查询验证。
- POST /api/enterprise-connections/{id}/close：关闭企业连接，保留本地浏览器登录。

返回company_id、name、url、mode=website_session、status、message、candidate_count、checked_at；不含账号凭证。NOT_CONNECTED、AWAITING_LOGIN、VERIFYING、VERIFIED、LOGIN_REQUIRED、ACCESS_RESTRICTED、SCHEMA_CHANGED、SOURCE_UNAVAILABLE、BROWSER_ERROR、CLOSED分别说明实际连接/查询状态。verified描述查询验证，不等于认证身份成功。

当前仅本地单用户服务。连接元数据位于内存，重启需重新验证；浏览器登录有效期由官网决定，不承诺固定时长。

## 本次验收

88项Python测试、18项Java测试、前端构建及三层smoke通过。真实5173代理→Java→Agent：14家连接状态可读取；京东open返回AWAITING_LOGIN并打开专用Chrome，未登录verify返回LOGIN_REQUIRED，close返回CLOSED；米哈游verify返回VERIFIED及9条真实候选。没有输入账号或读取真实简历，尚未验收用户登录后的受限平台是否解除限制。
