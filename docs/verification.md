# v0.1 验收记录

日期：2026-11-14，macOS arm64。

## 已通过

- 前端：TypeScript 严格检查、Vite 生产构建、Prettier 格式检查。
- Python：4 项 pytest 测试；完整 LangGraph 运行、50K 边界、面议开关、未知招聘者、含“某”名称、跨城市、年限、空结果、非法请求及技能词边界。`pip check` 无依赖冲突。
- Java：2 项 HTTP 集成测试；真实 Spring Boot 服务调用测试用 Agent HTTP 服务；校验参数、搜索响应、跨搜索草稿去重、简历版本不被覆盖、拒绝无关岗位、CSV BOM 与薪资字段。
- 三层联通：Vite 代理 → Java API → 实际 FastAPI/LangGraph，返回 4 个结果；草稿去重与 CSV 导出通过。
- 独立 Chrome 浏览器：输入及点击搜索，结果依次为 4 个、关闭面议后 3 个、门槛 61K 后 1 个、不存在关键词后 0 个；保存草稿后按钮禁用；无 JavaScript 页面异常。
- 布局：检查桌面 1440px 与移动端 390px，未出现横向溢出。
- Maven 3.9.9 下载归档与官方 SHA-512 一致；启动脚本通过 Bash 语法检查。
- 已在项目根目录 实际运行 `bash scripts/dev.sh`；Python 版本回退、锁定依赖安装、Maven 下载校验、后端构建与三服务启动成功，随后再次通过三层 smoke 检查。

## 实际运行版本

| 组件 | 版本 |
| --- | --- |
| Node.js | 24.22.1 |
| React | 19.3.1 |
| Vite | 7.3.8 |
| TypeScript | 5.9.3 |
| Python | 3.12.14 |
| FastAPI | 0.162.7 |
| LangGraph | 1.2.22 |
| JDK | 27.0.1.0.3（Java 源码以 release 21 编译） |
| Maven | 3.9.9 |
| Spring Boot | 3.5.7 |

前端由 package-lock.json 锁定实际依赖；Python 的 requirements.lock.txt 固定 48 项运行／测试依赖。pyproject.toml 表达兼容范围，常规启动使用锁文件。

## 未验收／未实现

- 本机没有 Docker；Compose 与 Dockerfile 已提供，未执行镜像构建和容器联通，不能将本机测试等同于容器测试。
- 未连接 BOSS、企业招聘官网或模型 API；未验证真实平台搜索与投递。
- 未实现用户认证、数据库持久化、PDF 解析、浏览器会话、异步队列或检查点恢复。
- 默认单用户本机运行；不适合直接部署公网或处理多用户真实账号。

复现入口见 README；浏览器验收可按上述 4→3→1→0 的步骤操作。
