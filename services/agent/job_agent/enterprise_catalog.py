"""Shareable filtered lists for the local workspace. Never fetch a caller-supplied URL."""
from datetime import datetime, timezone
from zoneinfo import ZoneInfo
import re
from urllib.parse import parse_qs, urlencode, urlsplit

from pydantic import BaseModel, ConfigDict, Field

from .enterprise import (COMPANIES, REGISTRY, EnterpriseConnector, EnterpriseError,
                         clean, location)
from .xiaohongshu import CITY_CODES
from .enterprise_categories import FILTER_SITES, LIST_SITES

# Official social portals use different taxonomies. Prefer the source label
# and only fall back to the title when it cannot be mapped.
RULES = {
    "技术": r"技术|程序|开发|研发|算法|架构|工程师|数据|运维|测试|tech\b|engineering|engineer|software|scientist|developer|architect",
    "产品": r"产品|product",
    "设计": r"设计|美术|交互|design|artist",
    "运营": r"运营|operations",
    "销售": r"销售|商务|sales|business development",
    "市场": r"市场|营销|品牌|marketing",
    "职能": r"职能|财务|法务|人力|行政|招聘|finance|legal|human resources|recruit",
}
CATEGORIES = [*RULES, "不限"]


class NativeFilter(BaseModel):
    model_config = ConfigDict(extra="forbid")
    id: str = Field(pattern=r"^[A-Za-z0-9_-]{1,100}$")
    codes: str = Field(max_length=1000, pattern=r"^[A-Za-z0-9_-]+(,[A-Za-z0-9_-]+)*$")


class NamedFilter(NativeFilter):
    name: str = Field(min_length=1, max_length=100)


# A saved link pins the filters for paging, even if the site changes its taxonomy.
MAX_LINK = 16384
MODES = {"netease": "radio", "meituan": "groups", "ctrip": "tree",
         "bytedance": "tree", "tencent": "tree", "amazon": "search", "microsoft": "search"}


def mode(company):
    if company not in FILTER_SITES:
        return "fallback"
    return MODES.get(company, "checkbox")


class LinkRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    city: str = Field(min_length=2, max_length=20)
    native: dict[str, NativeFilter | list[NamedFilter]] = Field(default_factory=dict, max_length=30)
    categories: dict[str, str] = Field(min_length=1, max_length=30)


class PageRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    listUrl: str = Field(max_length=MAX_LINK)
    page: int = Field(ge=1, le=100000)
    offset: int = Field(ge=0, le=10000000)


def options():
    return {"cities": list(CITY_CODES), "categories": CATEGORIES,
            "companies": [{"id": c["id"], "name": c["name"], "url": c["url"],
                           "supported": c["adapter"] not in ("pending", "login_page"),
                           "categoryMode": mode(c["id"]),
                           "categorySource": "FILTER" if c["id"] in FILTER_SITES else (
                               "LIST" if c["id"] in LIST_SITES else None)}
                          for c in COMPANIES]}


def list_url(company, city, category, native=None):
    fields = {"company": company, "city": city, "category": category}
    if company not in REGISTRY or city not in CITY_CODES or (not native and category not in CATEGORIES):
        raise EnterpriseError("请检查企业、城市及职业类别。", "INVALID_FILTER")
    if native is not None:
        many = isinstance(native, list)
        items = native if many else [native]
        if (company not in FILTER_SITES | LIST_SITES or not category.strip()
                or (not many and len(category) > 100)
                or (many and (mode(company) in ("radio", "fallback") or not 2 <= len(items) <= 128
                              or category != "、".join(i.name for i in items)))
                or len({i.id for i in items}) != len(items)
                or (company == "mihoyo" and any(not i.codes.isdigit() for i in items))):
            raise EnterpriseError("该企业不支持所选的职位类别组合。", "INVALID_FILTER")
        if many:
            fields["category"] = [item.name for item in items]
        fields.update(categoryId=[i.id for i in items], codes=[i.codes for i in items])
    url = "/#enterprise?" + urlencode(fields, doseq=True)
    if len(url) > MAX_LINK:
        raise EnterpriseError("官网筛选条件过长。", "INVALID_FILTER")
    return url


def links(request: LinkRequest):
    result = []
    for key, category in request.categories.items():
        url = list_url(key, request.city, category, request.native.get(key))
        c = REGISTRY[key]
        result.append({"id": key, "name": c["name"], "url": c["url"],
                       "supported": c["adapter"] not in ("pending", "login_page"),
                       "city": request.city, "category": category, "listUrl": url})
    return result


def parse_link(value, *, with_filter=False):
    try:
        fields = parse_qs(value.removeprefix("/#enterprise?"), strict_parsing=True, max_num_fields=386)
        args = (fields["company"][0], fields["city"][0], "、".join(fields["category"]))
        native = None
        if "categoryId" in fields:
            if len(fields["categoryId"]) == 1:
                native = NativeFilter(id=fields["categoryId"][0], codes=fields["codes"][0])
            else:
                native = [NamedFilter(id=i, codes=c, name=n) for i, c, n in zip(
                    fields["categoryId"], fields["codes"], fields["category"], strict=True)]
        if list_url(*args, native) == value:
            return (*args, native) if with_filter else args
    except (KeyError, ValueError, IndexError):
        pass
    raise EnterpriseError("列表链接无效，请重新生成。", "INVALID_FILTER")


def classify(row):
    for text in (clean(row.get("category")), clean(row.get("title"))):
        for category, pattern in RULES.items():
            if re.search(pattern, text, re.I):
                return category
    return None


def posted_at(value):
    if value is None or isinstance(value, (list, dict)):
        return None
    text = str(value).strip()
    if re.fullmatch(r"\d{10}|\d{13}", text):
        seconds = int(text) / (1000 if len(text) == 13 else 1)
        return datetime.fromtimestamp(seconds, timezone.utc).astimezone(ZoneInfo("Asia/Shanghai")).date().isoformat()
    return text[:100] or None


def job(company, row, city, category, selected=None):
    identifier = str(row["id"])
    title = clean(row.get("title"))
    url = row["url"]
    parsed = urlsplit(url)
    if (not re.fullmatch(r"[a-zA-Z0-9_-]{1,100}", identifier) or identifier == "None" or not title
            or parsed.scheme != "https" or parsed.netloc != urlsplit(company["url"]).netloc):
        raise EnterpriseError("职位标识、标题或详情链接异常。", "SCHEMA_CHANGED")
    place = location(row.get("location"))
    if city != "不限" and city not in place:
        return None
    native = category == "技术" and company["adapter"] in ("xiaohongshu", "ctrip", "mihoyo")
    if selected:
        actual = clean(row.get("category"))
        names = [item.name for item in selected] if isinstance(selected, list) else [category]
        if company["id"] in LIST_SITES | {"amazon"} and actual not in names:
            return None
        # Multiple requested filters are not evidence that a job belongs to all of them.
        role = (actual[:100] or None) if len(names) > 1 else category
    else:
        role = category if native else classify(row)
        if category != "不限" and role != category:
            return None
    description = clean(row.get("description"))
    if re.fullmatch(r"(工作职责|任职资格|优先条件|\s)*", description):
        description = ""
    return {"externalId": identifier, "title": title[:400], "url": url,
            "city": place[:500] if place != "地点未披露" else None,
            "category": role, "sourceCategory": clean(row.get("category"))[:200] or None,
            "description": description[:30000] or None, "postedAt": posted_at(row.get("postedAt")),
            **{k: clean(row.get(k))[:300] or None for k in
               ("salary", "education", "experience", "workAddress", "hrName")}}


def fetch_page(request: PageRequest):
    key, city, category, selected = parse_link(request.listUrl, with_filter=True)
    company = REGISTRY[key]
    if company["adapter"] in ("pending", "login_page"):
        raise EnterpriseError("官网仅提供入口，列表尚未适配。", "NOT_CONNECTED")
    if (request.page == 1) != (request.offset == 0):
        raise EnterpriseError("页码和起始位置不一致。", "INVALID_FILTER")
    source = EnterpriseConnector(key, city)
    try:
        filters = selected if isinstance(selected, list) else ([selected] if selected else [])
        groups = [i.codes.split(",") for i in filters]
        names = [i.name for i in selected] if isinstance(selected, list) else [category]
        rows, _, raw = source.fetch_rows("", page=request.page, offset=request.offset,
                                        category=category, groups=groups, names=names)
        # The cursor counts source rows, including excluded cities or job types.
        ids = [str(next(item[k] for k in ("positionId", "PostId", "id_icims", "jobUnionId",
                                         "postId", "jobId", "id") if item.get(k) is not None)) for item in raw]
        total = int(source.source_total) if source.source_total is not None else None
        if total is not None and (total < 0 or (not raw and request.offset < total)):
            raise EnterpriseError("官网总数与分页结果不一致，已保留当前页。", "SCHEMA_CHANGED")
        offset = request.offset + len(raw)
        more = bool(raw) and (total is None or offset < total)
        unique = {}
        for row in rows:
            item = job(company, row, city, category, selected)
            if item:
                unique[item["externalId"]] = item
        return {"companyId": key, "page": request.page, "nextOffset": offset, "hasNext": more,
                "sourceTotal": total, "sourceCount": len(raw), "sourceIds": sorted(set(ids)),
                "jobs": list(unique.values())}
    except (AttributeError, KeyError, TypeError, ValueError, StopIteration, IndexError) as exc:
        raise EnterpriseError("官网列表结构发生变化，进度已保留。", "SCHEMA_CHANGED") from exc
