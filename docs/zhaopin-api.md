# 智联官网只读 API 搜索

依据：移动官网 https://m.zhaopin.com/ 加载的官方脚本 `https://fecdn3.zhaopin.cn/m_zhaopin_com/index.web.f3efb764d8fc46ff4f223ba9d9f3f4ff.js` 定义的 `GET https://m.zhaopin.com/api/job/search-positions`。这是网站内部公开接口，不是有稳定性承诺的官方开放平台。

当前只验证上海，城市参数S_SOU_WORK_CITY=538（此前桌面浏览器链接的801实际不是上海，已移除）。关键词S_SOU_FULL_INDEX为原文，pageIndex从1开始，pageSize=15。请求不携带Cookie、账号Token、伪造签名或设备指纹，不操作账号。

响应code=200，data.list为职位列表。使用name、companyName、workCity、positionURL/positionUrl、salary60、workingExp、education、jobSkillTags、jobSummary；仅接受智联职位链接，http改为https，移除跟踪参数。无完整JD时明确标记摘要，招聘者身份保持unknown。“万”未注明月薪周期时保留原文并保持数字未知。分页由官网count和单页条数共同判断，不主动遍历。

新版搜索页脚本还有/api/sou/search-position，但本次无会话请求返回code=210，未采用它。桌面站返回验证内容，未尝试绕过。当前采用官网首页脚本中已取得正常职位响应的只读接口；后续遇到限制或结构变化会报错停止，不自动重试、不使用历史或演示数据替代。

UI→POST /api/zhaopin/search {query,city,page}→Java→POST /zhaopin/search→官网GET。成功后替换独立智联候选快照，再复用/api/platform-sync/zhaopin/jobs、/match、/save完成两阶段展示、本地筛选及显式保存。旧智联扩展推送不再覆盖API结果。首次搜索、修改关键词和分页均在JobSpace完成；筛选改动不访问官网，完整JD通过职位原文链接查看。

边界测试包含实际响应结构映射、空结果、未知身份、未确定薪资周期、跨域链接拒绝、请求参数和拒绝响应只调用一次。真实三层搜索验收结果随交付说明记录。

2026-11-18真实验收：通过5173前端代理→Java→Agent→智联接口，上海Java第一页取得15条，归一化15条均为unscored；测试简历及宽松薪资/身份条件下规则匹配6条。三层烟雾测试通过。
