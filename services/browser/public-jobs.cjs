// Read only the public list loaded by the careers page. No saved session,
// signed request replay, or caller-provided navigation targets.
const { chromium } = require("playwright-core");
const { readFileSync } = require("node:fs");

const sites = new Map([
  ["dewu", "https://careers.dewu.com/index/position/list"],
  ["xiaopeng", "https://xiaopeng.jobs.feishu.cn/index/position/list"],
  ["bytedance", "https://jobs.bytedance.com/experienced/position"],
  ["microsoft", "https://apply.careers.microsoft.com/careers"],
]);

function same(a, b) {
  return (
    Array.isArray(a) &&
    a.length === b.length &&
    [...a].sort().every((x, i) => x === [...b].sort()[i])
  );
}

function listing({ site, params }) {
  const url = new URL(sites.get(site));
  if (site === "microsoft") {
    const { location, start, filter_profession: professions = [] } = params;
    url.search = new URLSearchParams({ location, start });
    if (professions.length)
      url.searchParams.set("filter_profession", professions.join(","));
    return {
      url,
      path: "/api/pcsx/search",
      matches(request) {
        const q = new URL(request.url()).searchParams;
        return (
          q.get("location") === location &&
          q.get("start") === String(start) &&
          same(q.getAll("filter_profession"), professions)
        );
      },
      rows({ data, status }) {
        if (status !== 200) throw Error();
        return {
          count: data.count,
          positions: data.positions.map(
            ({ id, name, locations, department, postedTs }) => ({
              id,
              name,
              locations,
              department,
              postedTs,
            }),
          ),
        };
      },
    };
  }
  const {
    limit,
    offset,
    job_category_id_list: categories = [],
    job_function_id_list: functions = [],
    location_code_list: locations,
  } = params;
  url.search = new URLSearchParams({
    category: categories.join(","),
    functionCategory: functions.join(","),
    location: locations.join(","),
    current: offset / limit + 1,
    limit,
  });
  return {
    url,
    path: "/api/v1/search/job/posts",
    matches(request) {
      const body = request.postDataJSON();
      return (
        body.offset === offset &&
        body.limit === limit &&
        same(body.location_code_list || [], locations) &&
        same(body.job_category_id_list || [], categories) &&
        same(body.job_function_id_list || [], functions)
      );
    },
    rows({ data, code }) {
      if (code !== 0) throw Error();
      return {
        count: data.count,
        job_post_list: data.job_post_list.map((j) => ({
          id: j.id,
          title: j.title,
          description: j.description,
          requirement: j.requirement,
          city_info: { name: j.city_info?.name },
          city_list: (j.city_list || []).map((c) => ({ name: c.name })),
          job_category: { name: j.job_category?.name },
          job_function: { name: j.job_function?.name },
          publish_time: j.publish_time,
        })),
      };
    },
  };
}

async function collect(input) {
  const spec = listing(input);
  const browser = await chromium.launch({
    ...(process.env.JOBSPACE_CHROMIUM
      ? { executablePath: process.env.JOBSPACE_CHROMIUM }
      : { channel: "chrome" }),
    headless: true,
    timeout: 8000,
  });
  try {
    const page = await browser.newPage({ locale: "zh-CN" });
    let initialStatus;
    const [response] = await Promise.all([
      page
        .waitForResponse(
          (r) => {
            const url = new URL(r.url());
            if (
              url.origin !== spec.url.origin ||
              url.pathname !== spec.path ||
              r.request().method() === "OPTIONS" ||
              !spec.matches(r.request())
            )
              return false;
            // The site itself can finish rendering after a preliminary 405.
            // Only observe this navigation, never issue a retry ourselves.
            if (r.status() === 405) {
              initialStatus = r.status();
              return false;
            }
            return true;
          },
          { timeout: 19000 },
        )
        .catch((error) => {
          if (initialStatus && error.name === "TimeoutError") return null;
          throw error;
        }),
      page.goto(spec.url.href, { waitUntil: "commit", timeout: 16000 }),
    ]);
    if (!response) return { error: initialStatus };
    if (!response.ok()) return { error: response.status() };
    const data = spec.rows(await response.json());
    if (
      !Number.isSafeInteger(data.count) ||
      data.count < 0 ||
      new URL(page.url()).origin !== spec.url.origin
    )
      throw Error();
    return { data };
  } finally {
    await browser.close();
  }
}

if (require.main === module) {
  collect(JSON.parse(readFileSync(0, "utf8")))
    .then((result) => process.stdout.write(JSON.stringify(result)))
    .catch(() => {
      process.exitCode = 1;
    });
}
module.exports = { listing };
