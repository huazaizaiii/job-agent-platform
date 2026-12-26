"""Read career-site taxonomies without querying resumes or importing vacancies."""
import json
from pathlib import Path
import re
import subprocess
from uuid import NAMESPACE_URL, uuid5
from urllib.parse import urlsplit

from .enterprise import EnterpriseConnector, EnterpriseError, REGISTRY, clean

FILTER_SITES = {"xiaohongshu", "meituan", "ctrip", "mihoyo", "bytedance", "xiaopeng",
                "dewu", "tencent", "netease", "amazon", "microsoft", "alibaba"}
LIST_SITES = {"baidu"}


def _browser_options(key):
    driver = Path(__file__).resolve().parents[2] / "browser" / "public-categories.cjs"
    try:
        result = subprocess.run(["node", str(driver), key], timeout=30, check=True,
                                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        return json.loads(result.stdout)
    except (subprocess.SubprocessError, OSError, ValueError) as error:
        raise EnterpriseError("未能在独立 Chrome 中读取公开分类，请检查本机浏览器。") from error


def _filters(key, source):
    read = source._read
    if key == "xiaohongshu":
        data = read("POST", "https://job.xiaohongshu.com/websiterecruit/common/aggEnumList",
                    json={"applyType": "social", "typeList": ["JobTypeEnum", "PositionWorkplaceEnum"]})
        return data["data"]["JobTypeEnum"]
    if key == "meituan":
        data = read("GET", "https://zhaopin.meituan.com/api/official/job/search/enum",
                    params={"enumType": "JF"})
        return data["data"]
    if key == "ctrip":
        try:
            return _browser_options(key)
        except EnterpriseError:
            # The public transport can return English labels on systems without Chrome.
            pass
        data = read("POST", "https://careers.ctrip.com/api/oversea/getCategory",
                    json={"categorycode": "", "type": "OverseasCareersJobCategory", "head": {"language": "zh_CN", "version": "1"}})
        return [{"id": x["categoryCode"], "name": x["categoryName"], "parentId": x.get("parentCode")}
                for x in data["retValue"]]
    if key == "mihoyo":
        data = read("POST", "https://ats.openout.mihoyo.com/ats-portal/v2/common/enum_list/get",
                    headers={"current-request": "request"},
                    json={"key": "CompetencyTypeEnum", "channelDetailIds": [1], "hireType": 0})
        return [{"id": x["value"], "name": x["label"]} for x in data["data"]]
    if key == "alibaba":
        return [{"id": uuid5(NAMESPACE_URL, x["codes"]).hex, **x} for x in _browser_options(key)]
    if key == "microsoft":
        # Labels can differ from the actual Profession filter values.
        return [{"id": uuid5(NAMESPACE_URL, x["value"]).hex, "name": x["name"],
                 "codes": x["value"].encode().hex()} for x in _browser_options(key)]
    if key == "bytedance":
        return _browser_options(key)
    if key in ("dewu", "xiaopeng"):
        host = urlsplit(source.company["url"]).netloc
        data = read("GET", f"https://{host}/api/v1/config/job/filters/6",
                    headers={"website-path": "index", "Portal-Channel": "saas-career",
                             "Portal-Platform": "pc"})
        return data["data"]["job_function_list"]
    if key == "tencent":
        data = read("GET", "https://careers.tencent.com/tencentcareer/api/data/GetMultiDictionary",
                    params={"language": "zh-cn", "type": "OuterType"})
        return [{"id": x["Code"], "name": x["Name"], "parentId": x.get("ParentId") or None}
                for x in sorted(data["Data"]["OuterType"], key=lambda x: x.get("OrderNumber", 0))]
    if key == "netease":
        data = read("GET", "https://hr.163.com/api/hr163/options/positionType/queryItemList", params={"type": 0})
        # The "other" option is a single selection covering multiple official codes.
        return [{"id": x["id"].replace(",", "_"), "codes": x["id"], "name": x["name"]}
                for x in data["data"]]
    if key == "amazon":
        data = read("GET", "https://www.amazon.jobs/en/search.json",
                    params={"country": "CHN", "loc_query": "China", "base_query": "",
                            "offset": 0, "result_limit": 10, "facets[]": "category"})
        return _labels([name for item in data["facets"]["category_facet"] for name in item])
    if key in LIST_SITES:
        rows, _, _ = source.fetch_rows("", category="不限")
        return _labels([row.get("category") for row in rows])
    raise EnterpriseError("该官网尚未适配职位类别。", "INVALID_FILTER")


def _labels(values):
    # Some sites expose only a label. Use a stable local key.
    names = dict.fromkeys(clean(v) for v in values if v)
    return [{"id": uuid5(NAMESPACE_URL, name).hex, "name": name} for name in names if name]


def _tree(key, items):
    rows = {}
    children = {}
    compound = {}

    def add(item, parent=None):
        code = str(item.get("id") or item.get("code") or "")
        name = clean(item["name"])
        parent = item.get("parentId") or parent
        if (not re.fullmatch(r"[A-Za-z0-9_-]{1,100}", code) or not name or len(name) > 100
                or code in rows):
            raise ValueError()
        if key in ("netease", "alibaba", "microsoft"):
            compound[code] = item["codes"].split(",")
        rows[code] = {"id": code, "name": name, "parentId": parent,
                      "source": "LIST" if key in LIST_SITES else "FILTER"}
        children.setdefault(parent, []).append(code)
        for child in item.get("children") or []:
            add(child, code)

    for item in items:
        add(item)
    result = []

    def visit(code):
        row = rows[code]
        subs = children.get(code, [])
        values = compound.get(code, [code])
        if key in ("ctrip", "bytedance"):
            values += subs
        elif key == "tencent" and subs:
            values = subs
        elif key == "meituan" and row["parentId"]:
            values = [row["parentId"], code]
        result.append({**row, "codes": ",".join(values)})
        for child in subs:
            visit(child)

    for root in children.get(None, []):
        visit(root)
    if not result or len(result) != len(rows):
        raise ValueError()
    return result


def categories(key):
    if key not in REGISTRY:
        raise EnterpriseError("企业不在已配置名单中。", "INVALID_FILTER")
    try:
        return _tree(key, _filters(key, EnterpriseConnector(key, "不限")))
    except (ValueError, TypeError, KeyError, IndexError, AttributeError) as exc:
        raise EnterpriseError("官网未返回有效的职位类别，已保留原有选项。", "SCHEMA_CHANGED") from exc
