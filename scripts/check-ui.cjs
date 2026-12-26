// Read-only acceptance checks against the local workspace. Never start a search or collector.
const assert = require("node:assert/strict");
const {
  chromium,
} = require("../services/browser/node_modules/playwright-core");
const base = "http://127.0.0.1:" + Number(process.env.SMOKE_PORT || 5173);
async function verify() {
  const browser = await chromium.launch({ channel: "chrome", headless: true });
  try {
    const page = await browser.newPage({
      viewport: { width: 1440, height: 960 },
    });
    const failures = [];
    page.setDefaultTimeout(8000);
    page.on("pageerror", (e) => failures.push(e.name));
    page.on("response", (response) => {
      const path = new URL(response.url()).pathname;
      if (path.startsWith("/api/") && response.status() >= 400)
        failures.push([path, response.status()]);
    });
    await page.route("**/*", (route) => {
      const req = route.request(),
        url = new URL(req.url());
      if (url.origin !== base) return route.abort();
      if (
        req.method() !== "GET" &&
        !/^\/api\/platform-sync\/(liepin|zhaopin)\/jobs$/.test(url.pathname)
      ) {
        failures.push(["unexpected write", url.pathname]);
        return route.abort();
      }
      return route.continue();
    });
    const button = (name) => page.getByRole("button", { name, exact: true });
    const fit = async () =>
      assert.equal(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= innerWidth,
        ),
        true,
        "horizontal overflow",
      );
    await page.goto(base);
    await page.locator(".chart-day").last().waitFor();
    await page.waitForFunction(
      () => document.querySelectorAll(".chart-day").length === 30,
    );
    await page.waitForFunction(
      () => document.querySelector(".results-head .count")?.textContent !== "…",
    );
    const total = Number(
      await page.locator(".results-head .count").innerText(),
    );
    assert.equal(await page.locator(".vacancy").count(), Math.min(50, total));
    const librarySearch = page.getByRole("search", { name: "BOSS 岗位库" });
    const bossQuery = librarySearch.getByLabel("搜索已采集岗位");
    const bossSort = librarySearch.getByLabel("岗位排序");
    assert.equal(await bossSort.inputValue(), "HR");
    const companies = page.getByRole("group", {
      name: "按岗位数排序的企业",
      exact: true,
    });
    const verifyLabels = async (expected) => {
      const counts = await companies.locator("b").allTextContents();
      const [all, ...values] = counts.map(Number);
      assert.equal(all, expected);
      assert.equal(
        values.reduce((sum, n) => sum + n, 0),
        expected,
      );
      assert.deepEqual(
        values,
        [...values].sort((a, b) => b - a),
      );
      return values;
    };
    const verifyRecruiters = async (date = null) => {
      const colors = new Map();
      const badges = await page
        .locator(".vacancy")
        .evaluateAll((cards) =>
          cards.map((card) => [
            card.dataset.hrGroup,
            getComputedStyle(card).borderLeftColor,
            getComputedStyle(card.querySelector(".recruiter")).backgroundColor,
          ]),
        );
      for (const [i, [number, edge, badge]] of badges.entries()) {
        if (!number) continue;
        assert.equal(edge, badge);
        if (colors.has(number)) assert.equal(colors.get(number), badge);
        colors.set(number, badge);
        // HR order keeps groups contiguous. Check both sides and the rows
        // above in a 1-, 2- or 3-column layout, even after filtering by day.
        for (const [other, color] of badges.slice(Math.max(0, i - 3), i)) {
          if (!other || other === number) continue;
          const rgb = (value) => value.match(/\d+/g).map(Number);
          const a = rgb(color),
            b = rgb(badge);
          assert.ok(
            Math.hypot(...a.map((v, k) => v - b[k])) > 100,
            "neighboring HR groups need distinct solid colors",
          );
        }
      }
      const group = page.locator(".vacancy .hr-group").first();
      if (await group.count()) {
        const [peers] = await Promise.all([
          page.waitForResponse((r) =>
            new URL(r.url()).searchParams.has("hrName"),
          ),
          group.click(),
        ]);
        const params = new URL(peers.url()).searchParams;
        const body = await peers.json();
        assert.equal(params.get("date"), date);
        const number = body.items[0].hrGroupNumber;
        assert.equal(
          await group.locator(".hr-number").innerText(),
          "HR " + number,
        );
        assert.ok(
          (await group.innerText()).includes(
            (date ? "当天 " : "同公司 ") + body.total + " 岗",
          ),
        );
        if (date) {
          for (const job of body.items) {
            const shanghai = new Date(
              Date.parse(job.firstSyncedAt) + 8 * 3600000,
            );
            assert.equal(shanghai.toISOString().slice(0, 10), date);
          }
        }
        assert.ok(body.total >= 2 && params.get("companyId"));
        assert.ok(
          body.items.every(
            (job) =>
              job.companyId === params.get("companyId") &&
              job.hrGroupNumber === number &&
              job.hrJobCount === body.total,
          ),
        );
        const dialog = page.getByRole("dialog", {
          name: "同公司同名 HR 的岗位",
        });
        await dialog.locator(".hr-position").first().waitFor();
        assert.equal(
          await dialog.locator(".hr-position").count(),
          body.items.length,
        );
        await page.keyboard.press("Escape");
        await dialog.waitFor({ state: "hidden" });
      }
    };
    const initialLabels = await verifyLabels(total);
    if (initialLabels.length) {
      const firstCompany = companies.getByRole("button").nth(1);
      await firstCompany.click();
      await page.waitForFunction(
        (n) =>
          document.querySelector(".results-head .count")?.textContent ===
          String(n),
        initialLabels[0],
      );
      assert.equal(await firstCompany.getAttribute("aria-pressed"), "true");
      assert.deepEqual(await verifyLabels(total), initialLabels);
      await firstCompany.click();
      await page.waitForFunction(
        (n) =>
          document.querySelector(".results-head .count")?.textContent ===
          String(n),
        total,
      );
      assert.equal(
        await companies
          .getByRole("button")
          .first()
          .getAttribute("aria-pressed"),
        "true",
      );
    }
    await bossQuery.fill("JobSpace-no-match-100%_");
    await bossQuery.press("Enter");
    await page.getByText("没有找到匹配的岗位", { exact: true }).waitFor();
    await verifyLabels(0);
    const [sortedJobs] = await Promise.all([
      page.waitForResponse((response) => {
        const url = new URL(response.url());
        return (
          url.pathname.endsWith("/boss/collector/jobs") &&
          url.searchParams.get("sort") === "FIRST_SEEN_AT"
        );
      }),
      bossSort.selectOption("FIRST_SEEN_AT"),
    ]);
    assert.equal(
      new URL(sortedJobs.url()).searchParams.get("q"),
      await bossQuery.inputValue(),
    );
    await librarySearch.getByRole("button", { name: "清空" }).click();
    await bossSort.selectOption("HR");
    await page.waitForFunction(
      (n) =>
        document.querySelector(".results-head .count")?.textContent ===
        String(n),
      total,
    );
    if (total) {
      // Exercise confirmation and selection only. This check never writes to the workspace.
      const firstCard = page.locator(".vacancy").first();
      await firstCard.locator(".delete-job").click();
      const confirm = page.getByRole("dialog", { name: "删除岗位" });
      await confirm.getByRole("button", { name: "取消" }).click();
      await firstCard.getByRole("checkbox").check();
      await button("批量删除").click();
      assert.equal(await confirm.locator(".job-move-list li").count(), 1);
      await confirm.getByRole("button", { name: "取消" }).click();
      await button("清空选择").click();
      assert.equal(await button("批量删除").isDisabled(), true);
      await verifyRecruiters();
      await page.locator(".job-title").first().click();
      await page.getByRole("dialog", { name: "岗位详情" }).waitFor();
      await page.keyboard.press("Escape");
      await button("列表视图").click();
      await page.locator(".list-mode").waitFor();
      assert.equal(
        await page.locator(".list-mode .employer-name").count(),
        Math.min(total, 50),
      );
      assert.deepEqual(await verifyLabels(total), initialLabels);
      await fit();
      await button("卡片视图").click();
      if (total > 50) {
        await button("下一页").click();
        await page.waitForFunction(() =>
          document.querySelector(".pager small")?.textContent.startsWith("51 "),
        );
        assert.deepEqual(await verifyLabels(total), initialLabels);
        await button("上一页").click();
      }
    }
    const day = page.locator(".chart-day:has(.bar:not(.zero))").last();
    if (await day.count()) {
      const expected = Number(await day.locator("b").innerText());
      await day.click();
      await page.locator(".daily-companies button").nth(1).waitFor();
      const counts = await page
        .locator(".daily-companies b")
        .evaluateAll((nodes) => nodes.map((n) => Number(n.textContent)));
      assert.deepEqual(
        counts.slice(1),
        counts.slice(1).sort((a, b) => b - a),
      );
      assert.equal(counts[0], expected);
      assert.equal(
        counts.slice(1).reduce((a, b) => a + b, 0),
        expected,
      );
      await verifyRecruiters(
        (await day.getAttribute("aria-label")).slice(0, 10),
      );
      await page.locator(".daily-companies button").nth(1).click();
      await page.waitForFunction(
        (n) =>
          document.querySelector(".results-head .count").textContent ===
          String(n),
        counts[1],
      );
      await button("清除日期").click();
      await page.waitForFunction(
        (n) =>
          document.querySelector(".results-head .count")?.textContent ===
          String(n),
        total,
      );
      assert.deepEqual(await verifyLabels(total), initialLabels);
    }
    await button("近 7 天").click();
    assert.equal(await page.locator(".chart-day").count(), 7);
    await button("近 30 天").click();
    await button("查询企业").click();
    await button("采集岗位").click();
    await page.locator("#collection").waitFor();
    await page.locator("#directory").waitFor();
    const scope = page.locator(".company-scope");
    const primary = scope.locator(".primary");
    if (
      (await primary.count()) &&
      (await scope.locator(".scope-row").count())
    ) {
      const detail = page.locator("#collection").getByLabel(/详情要求关键词/);
      if ((await primary.isEnabled()) && (await detail.isEditable())) {
        const saved = await detail.inputValue();
        await detail.fill("");
        assert.equal(await primary.isEnabled(), true);
        await detail.fill(saved);
      }
      await scope.getByRole("button", { name: "清空", exact: true }).click();
      assert.equal(await primary.isDisabled(), true);
      await scope.getByRole("checkbox").first().check();
      assert.match(await primary.innerText(), /· 1 家/);
      await scope.getByRole("button", { name: "全选", exact: true }).click();
      const group = scope.locator(".scope-groups button").nth(1);
      if (await group.count()) {
        await group.click();
        assert.equal(
          await scope.locator(".scope-row").count(),
          Number(await group.locator("b").innerText()),
        );
        await group.click();
      }
      const company = await scope
        .locator(".scope-row strong")
        .first()
        .innerText();
      const search = scope.getByRole("searchbox");
      await search.fill(company);
      assert.ok(await scope.locator(".scope-row").count());
      await search.fill("");
    }
    const remove = page.locator("#directory .remove-company:enabled").first();
    if (await remove.count()) {
      const before = await page.locator(".company-chip").count();
      await remove.click();
      await page
        .getByRole("dialog", { name: "删除企业" })
        .getByRole("button", { name: "取消" })
        .click();
      assert.equal(await page.locator(".company-chip").count(), before);
    }
    for (const width of [1440, 1024, 768, 390, 360]) {
      await page.setViewportSize({ width, height: 850 });
      await fit();
      await page.waitForFunction(() => {
        const c = document.querySelector(".chart-scroll");
        return c.scrollWidth - c.scrollLeft - c.clientWidth < 2;
      });
    }
    await button("收起查询企业").click();
    await button("收起采集岗位").click();
    await button("上传简历").click();
    await page.getByRole("dialog", { name: "我的简历" }).waitFor();
    await page.keyboard.press("Escape");
    await button("切换侧栏").click();
    await page.getByRole("link", { name: "企业联合搜索" }).click();
    await page.getByRole("heading", { name: "企业联合搜索" }).waitFor();
    const openLinks = button("企业招聘链接");
    await openLinks.waitFor();
    if ((await openLinks.getAttribute("aria-expanded")) !== "true")
      await openLinks.click();
    await page.getByLabel("工作城市").waitFor();
    const visibleCompanies = await page
      .locator("#site-links .site-link .category-field")
      .count();
    assert.equal(
      visibleCompanies +
        (await page.locator("#site-links .site-removed button").count()),
      14,
    );
    assert.equal(
      await page.getByText("猎聘授权配置", { exact: true }).count(),
      0,
    );
    assert.equal(await page.locator("main .filters").count(), 0);
    const linksPanel = page.locator("#site-links");
    assert.equal(await linksPanel.getByText("批量设置通用类别").count(), 0);
    assert.equal(
      await linksPanel.locator('optgroup[label="通用类别"]').count(),
      0,
    );
    if (visibleCompanies) {
      await linksPanel.locator(".site-link-actions button").waitFor();
      const remove = linksPanel.locator(".site-link-controls button").first();
      if (await remove.isEnabled()) {
        await remove.click();
        const dialog = page.getByRole("dialog", { name: "删除企业" });
        await dialog.getByRole("button", { name: "取消" }).click();
        await dialog.waitFor({ state: "hidden" });
      }
    }
    assert.equal(
      await linksPanel.locator(".site-toolbar button.primary").count(),
      0,
    );
    await button("同步官网类别").waitFor();
    await page.getByText("正在读取已保存类别…").waitFor({ state: "hidden" });
    for (const [name, role] of [
      ["小红书", "checkbox"],
      ["网易", "radio"],
      ["腾讯", "checkbox"],
    ]) {
      const trigger = button(name + "职业类别");
      if (!(await trigger.count())) continue;
      await trigger.click();
      const popup = page.locator(".category-menu:popover-open");
      const choices = popup.getByRole(role);
      await choices.first().click();
      await choices.nth(1).click();
      if (role === "radio")
        assert.equal(await popup.locator("input:checked").count(), 1);
      await fit();
      await page.keyboard.press("Escape");
      await popup.waitFor({ state: "hidden" });
    }
    await page.getByLabel("工作城市").selectOption("北京");
    await fit();
    await button("收起企业招聘链接").click();
    const openCollector = button("采集岗位");
    if ((await openCollector.getAttribute("aria-expanded")) !== "true")
      await openCollector.click();
    await page.locator("#site-collection").waitFor();
    const library = page.locator("#site-library");
    if (await library.count()) {
      const search = library.getByLabel("搜索已采集岗位");
      const sort = library.getByRole("combobox", { name: "排序" });
      assert.equal(await sort.inputValue(), "POSTED_AT");
      await search.fill("JobSpace-UI-search-unmatched-%_");
      await search.press("Enter");
      await library.getByText("没有找到匹配的岗位").waitFor();
      const [sorted] = await Promise.all([
        page.waitForResponse((r) => {
          const url = new URL(r.url());
          return (
            url.pathname.endsWith("/enterprise/catalog/jobs") &&
            url.searchParams.get("sort") === "FIRST_SEEN_AT"
          );
        }),
        sort.selectOption("FIRST_SEEN_AT"),
      ]);
      assert.equal(
        new URL(sorted.url()).searchParams.get("q"),
        await search.inputValue(),
      );
      await library.getByRole("button", { name: "清空" }).click();
      assert.equal(await search.inputValue(), "");
      assert.equal(await sort.inputValue(), "FIRST_SEEN_AT");
    }
    await fit();
    await page.setViewportSize({ width: 1440, height: 960 });
    for (const name of [
      "猎聘",
      "智联招聘",
      "定时任务",
      "投递草稿",
      "搜索历史",
      "BOSS直聘",
    ]) {
      await page.getByRole("link", { name }).click();
      await page
        .getByRole("heading", {
          name: name === "BOSS直聘" ? "岗位库" : new RegExp(name),
        })
        .first()
        .waitFor();
      await fit();
      if (name === "定时任务") {
        await button("创建定时任务").click();
        const platform = page.getByLabel("采集平台");
        for (const id of ["enterprise", "zhaopin", "liepin", "boss"]) {
          await platform.selectOption(id);
          assert.equal(
            await page.locator("[name=resumeId]").count(),
            Number(id === "zhaopin" || id === "liepin"),
          );
          const panel = page.locator("dialog .schedule-parameters");
          assert.equal(
            await panel.locator("[name=keyword]").count(),
            Number(id === "boss"),
          );
          assert.equal(
            await panel.locator("[name=city]").count(),
            Number(id !== "enterprise"),
          );
          if (id === "enterprise") {
            await panel
              .getByText(/采集企业|生成并保存可采集/)
              .first()
              .waitFor();
          }
          if (id === "zhaopin") {
            assert.equal(
              await panel.locator("[name=city]").inputValue(),
              "上海",
            );
            assert.equal(
              await panel.locator("[name=city]").isEditable(),
              false,
            );
          }
          if (id === "liepin") {
            assert.equal(await panel.locator("[name=city]").isEditable(), true);
            await panel.getByText("查看猎聘授权").waitFor();
          }
        }
        assert.equal(
          await page.locator("[name=keyword]").inputValue(),
          "spark",
        );
        const detail = page.locator("[name=requiredKeyword]");
        assert.equal(await detail.inputValue(), "");
        assert.equal(
          await detail.evaluate((input) => input.checkValidity()),
          true,
        );
        assert.equal(
          (await page.locator("[name=keyword]").getAttribute("required")) !==
            null,
          true,
        );
        await page.getByLabel("执行频率").selectOption("custom");
        await page
          .getByLabel("Cron 表达式", { exact: true })
          .fill("0 9 * * MON-FRI");
        await page.setViewportSize({ width: 360, height: 840 });
        await fit();
        await page.keyboard.press("Escape");
        await page.setViewportSize({ width: 1440, height: 960 });
      }
    }
    assert.deepEqual(failures, []);
    console.log(
      "PASS: workspace navigation, layout, trends, controls and dialogs.",
      total ? "Catalog populated." : "Empty catalog, skipped data checks.",
    );
  } finally {
    await browser.close();
  }
}
verify().catch((error) => {
  console.error(error.message);
  process.exitCode = 1;
});
