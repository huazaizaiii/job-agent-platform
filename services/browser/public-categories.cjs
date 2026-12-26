// Only category fields from public, fresh Chrome contexts cross the process boundary.
const { chromium } = require("playwright-core");

const sites = {
  alibaba: {
    url: "https://talent.alibaba.com/off-campus/position-list",
    path: "/category/unified/list",
    rows({ success, content }) {
      if (!success) throw Error();
      return content.map(({ code, name }) => ({ codes: code, name }));
    },
  },
  microsoft: {
    url: "https://apply.careers.microsoft.com/careers",
    path: "/api/pcsx/search",
    rows({ data }) {
      const { smartFilters, allFilters } = data.filterDef;
      const filter = [
        ...Object.values(smartFilters),
        ...Object.values(allFilters),
      ]
        .flat()
        .find(
          (f) => f.filterName === "profession" && f.type === "multi_select",
        );
      return filter.options.map(({ label, value }) => ({ name: label, value }));
    },
  },
  bytedance: {
    url: "https://jobs.bytedance.com/experienced/position",
    path: "/api/v1/config/job/filters/2",
    rows({ data }) {
      const item = ({ id, name, children }) => ({
        id,
        name,
        children: (children || []).map(item),
      });
      return data.job_type_list.map(item);
    },
  },
  ctrip: {
    url: "https://careers.ctrip.com/index.html#/experienced/jobList",
    path: "/api/oversea/getCategory",
    type: "OverseasCareersJobCategory",
    rows({ retValue }) {
      return retValue.map(({ categoryCode, categoryName, parentCode }) => ({
        id: categoryCode,
        name: categoryName,
        parentId: parentCode,
      }));
    },
  },
};

(async () => {
  const site = sites[process.argv[2]];
  if (!site) throw Error();
  const browser = await chromium.launch({
    ...(process.env.JOBSPACE_CHROMIUM
      ? { executablePath: process.env.JOBSPACE_CHROMIUM }
      : { channel: "chrome" }),
    headless: true,
    timeout: 8000,
  });
  try {
    const page = await browser.newPage({ locale: "zh-CN" });
    const [response] = await Promise.all([
      page.waitForResponse(
        (r) => {
          const url = new URL(r.url());
          return (
            url.origin === new URL(site.url).origin &&
            url.pathname === site.path &&
            (!site.type || r.request().postDataJSON()?.type === site.type)
          );
        },
        { timeout: 14000 },
      ),
      page.goto(site.url, { waitUntil: "commit", timeout: 14000 }),
    ]);
    process.stdout.write(JSON.stringify(site.rows(await response.json())));
  } finally {
    await browser.close();
  }
})().catch(() => {
  process.exitCode = 1;
});
