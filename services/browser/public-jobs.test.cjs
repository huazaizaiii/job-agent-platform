const { test } = require("node:test");
const assert = require("node:assert/strict");
const { listing } = require("./public-jobs.cjs");

test("only matching cities, job filters and offsets advance a public list", () => {
  const params = {
    limit: 20,
    offset: 20,
    job_function_id_list: ["12", "14"],
    location_code_list: ["CT_125"],
  };
  const spec = listing({ site: "xiaopeng", params });
  const matches = (overrides) =>
    spec.matches({ postDataJSON: () => ({ ...params, ...overrides }) });
  assert.equal(spec.url.searchParams.get("current"), "2");
  assert.equal(spec.url.searchParams.get("functionCategory"), "12,14");
  assert.ok(matches({ job_function_id_list: ["14", "12"] }));
  assert.ok(!matches({ offset: 0 }));
  assert.ok(!matches({ location_code_list: [] }));
  assert.ok(!matches({ job_function_id_list: ["12"] }));
  assert.throws(() => listing({ site: "https://example.org", params }));
  assert.throws(() => spec.rows({ code: 1 }));
});

test("Microsoft page uses a single multi-select and verifies both selected values", () => {
  const spec = listing({
    site: "microsoft",
    params: {
      location: "Shanghai, China",
      start: 10,
      filter_profession: ["software engineering", "marketing"],
    },
  });
  assert.deepEqual(spec.url.searchParams.getAll("filter_profession"), [
    "software engineering,marketing",
  ]);
  const q = new URL(spec.url);
  q.searchParams.set("filter_profession", "marketing");
  const request = { url: () => q.href };
  assert.ok(!spec.matches(request));
  q.searchParams.append("filter_profession", "software engineering");
  assert.ok(spec.matches(request));
  q.searchParams.set("start", "0");
  assert.ok(!spec.matches(request));
});
