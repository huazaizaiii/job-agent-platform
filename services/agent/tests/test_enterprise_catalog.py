import pytest
from fastapi.testclient import TestClient

from job_agent.enterprise import EnterpriseError
from job_agent.enterprise_catalog import PageRequest, list_url, fetch_page, parse_link
from job_agent.main import app


def test_filtered_links_are_scoped_to_registered_sites():
    client = TestClient(app)
    options = client.get("/enterprise/catalog/options").json()
    items = client.post("/enterprise/catalog/links", json={
        "city": "北京", "categories": {"meituan": "产品", "tencent": "技术", "jd": "不限"}
    }).json()
    assert len(options["companies"]) == 14
    assert parse_link(items[0]["listUrl"]) == ("meituan", "北京", "产品")
    assert parse_link(items[1]["listUrl"]) == ("tencent", "北京", "技术")
    assert not items[2]["supported"]
    for value in ["https://invalid.example", items[0]["listUrl"] + "&page=10",
                  items[0]["listUrl"].replace("meituan", "unknown")]:
        with pytest.raises(EnterpriseError):
            parse_link(value)
    with pytest.raises(EnterpriseError, match="尚未适配"):
        fetch_page(PageRequest(listUrl=items[2]["listUrl"], page=1, offset=0))


def test_empty_local_page_is_not_end_and_no_detail_or_resume_needed(monkeypatch):
    calls = []

    def fake(method, url, **kw):
        assert url.endswith("/Query")
        number = kw["params"]["pageIndex"]
        calls.append(number)
        return {"Code": 200, "Data": {"Count": 2, "Posts": [{
            "PostId": str(number), "RecruitPostName": "合成产品经理",
            "LocationName": "上海" if number == 1 else "北京", "CategoryName": "产品"
        }]}}

    monkeypatch.setattr("job_agent.enterprise.read", fake)
    url = list_url("tencent", "北京", "产品")
    first = fetch_page(PageRequest(listUrl=url, page=1, offset=0))
    assert first["jobs"] == [] and first["hasNext"] and first["nextOffset"] == 1
    second = fetch_page(PageRequest(listUrl=url, page=2, offset=first["nextOffset"]))
    assert not second["hasNext"] and len(second["jobs"]) == 1
    assert second["jobs"][0]["description"] is None
    assert second["jobs"][0]["salary"] is None and calls == [1, 2]


def test_offset_and_category_are_independent_of_filtered_count(monkeypatch):
    def fake(method, url, **kw):
        assert kw["params"]["offset"] == 100
        return {"hits": 101, "jobs": [{"id_icims": 501, "title": "Synthetic Product Manager",
                "city": "Shanghai", "job_category": "Product", "job_path": "/en/jobs/501"}]}

    monkeypatch.setattr("job_agent.enterprise.read", fake)
    result = fetch_page(PageRequest(listUrl=list_url("amazon", "上海", "产品"), page=2, offset=100))
    assert result["nextOffset"] == 101 and not result["hasNext"]
    assert result["jobs"][0]["externalId"] == "501"


def test_malformed_and_restricted_pages_are_not_success(monkeypatch):
    req = PageRequest(listUrl=list_url("meituan", "不限", "不限"), page=1, offset=0)
    for data in [{"status": 0}, {"status": 1, "data": {"list": None}},
                 {"status": 1, "data": {"list": [], "page": {"totalCount": 3}}}]:
        monkeypatch.setattr("job_agent.enterprise.read", lambda *a, **kw: data)
        with pytest.raises(EnterpriseError):
            fetch_page(req)


def test_native_categories_meituan_child_used_for_query_and_not_classified(monkeypatch):
    client = TestClient(app)
    def read(method, url, **kw):
        if method == "GET":
            assert kw["params"]["enumType"] == "JF"
            return {"data": [{"name": "技术类", "code": "1", "children": [
                {"name": "质量保障", "code": "11"}]}]}
        assert kw["json"]["jfJgList"] == [{"code": "1", "subCode": ["11"]}]
        return {"status": 1, "data": {"list": [{"jobUnionId": 10, "name": "合成岗位",
                "cityList": [{"name": "上海"}]}]}}
    monkeypatch.setattr("job_agent.enterprise.read", read)
    rows = client.get("/enterprise/catalog/categories/meituan").json()
    assert rows[1] == dict(id="11", parentId="1", name="质量保障", codes="1,11", source="FILTER")
    link = client.post("/enterprise/catalog/links", json={"city": "上海", "categories": {"meituan": "质量保障"},
                       "native": {"meituan": {"id": "11", "codes": "1,11"}}}).json()[0]["listUrl"]
    assert "categoryId=11" in link and "codes=1%2C11" in link
    page = fetch_page(PageRequest(listUrl=link, page=1, offset=0))
    assert page["jobs"][0]["category"] == "质量保障"
    with pytest.raises(EnterpriseError):
        parse_link(link.replace("codes=1", "codes=//test"))
    with pytest.raises(EnterpriseError):
        parse_link(link.replace("meituan", "jd"))


def test_category_parent_expansion_and_bad_results(monkeypatch):
    from job_agent.enterprise_categories import categories
    def data(*a, **kw):
        return {"Data": {"OuterType": [{"Code": "21", "Name": "开发", "ParentId": "2"},
                         {"Code": "22", "Name": "测试", "ParentId": "2"},
                         {"Code": "2", "Name": "研发"}]}}
    monkeypatch.setattr("job_agent.enterprise.read", data)
    assert [x["codes"] for x in categories("tencent")] == ["21,22", "21", "22"]
    monkeypatch.setattr("job_agent.enterprise_categories._browser_options", lambda key: [
        {"id": "P", "name": "技术"}, {"id": "C", "name": "测试", "parentId": "P"}])
    assert categories("ctrip")[0]["codes"] == "P,C"
    for invalid in [[], [{"id": "P", "parentId": "X", "name": "孤立"}],
                    [{"id": "A", "name": "一"}, {"id": "A", "name": "二"}]]:
        monkeypatch.setattr("job_agent.enterprise_categories._filters", lambda *a: invalid)
        with pytest.raises(EnterpriseError):
            categories("tencent")


def test_netease_compound_option_roundtrip(monkeypatch):
    from job_agent.enterprise_categories import categories
    def read(method, url, **kw):
        if method == "GET":
            return {"data": [{"id": "00,99", "name": "其他"}]}
        assert kw["json"]["postType"] == "00,99"
        return {"code": 200, "data": {"list": [], "total": 0}}
    monkeypatch.setattr("job_agent.enterprise.read", read)
    value = categories("netease")[0]
    assert value["codes"] == "00,99"
    from job_agent.enterprise_catalog import NativeFilter
    url = list_url("netease", "不限", value["name"], NativeFilter(id=value["id"], codes=value["codes"]))
    assert not fetch_page(PageRequest(listUrl=url, page=1, offset=0))["hasNext"]


def multi_url(company, choices):
    from job_agent.enterprise_catalog import NamedFilter
    return list_url(company, "上海", "、".join(c[1] for c in choices), [
        NamedFilter(id=key, name=name, codes=codes) for key, name, codes in choices
    ])


def test_multi_select_roundtrip_and_single_only_guard():
    items = [("01","技术","01"),("03","游戏程序","03")]
    with pytest.raises(EnterpriseError):
        multi_url("netease", items)
    with pytest.raises(EnterpriseError):
        multi_url("ctrip", items+items)
    url = multi_url("ctrip", [(str(i),"设计、开发 & 数据",str(i)) for i in range(22)])
    assert len(url) > 500
    selected = parse_link(PageRequest(listUrl=url,page=1,offset=0).listUrl,with_filter=True)[-1]
    assert len(selected) == 22 and selected[0].name == "设计、开发 & 数据"
    with pytest.raises(EnterpriseError):
        parse_link(url.rsplit("&", 1)[0])


def test_meituan_multiple_families_grouped_at_every_page(monkeypatch):
    def read(method,url,**kw):
        assert kw["json"]["jfJgList"] == [{"code":"11","subCode":["111","112"]},{"code":"12","subCode":[]}]
        assert kw["json"]["page"]["pageNo"] == 2
        return {"status":1,"data":{"list":[{"jobUnionId":1,"name":"合成岗位","cityList":[{"name":"上海"}],
                                            "jobFamily":"技术类"}]}}
    monkeypatch.setattr("job_agent.enterprise.read", read)
    url = multi_url("meituan",[("111","测试","11,111"),("112","开发","11,112"),("12","产品","12")])
    result = fetch_page(PageRequest(listUrl=url,page=2,offset=100))
    assert result["jobs"][0]["category"] == "技术类"


@pytest.mark.parametrize("site,field,expected", [
    ("mihoyo","competencyTypes",[1,2]),("tencent","categoryId","1,2"),
    ("dewu","job_function_id_list",["1","2"]),("bytedance","job_category_id_list",["1","2"]),
    ("amazon","category[]",["设计","开发"]),("ctrip","jobFamilyGroupCode",["1","2"]),
    ("xiaohongshu","jobTypes",["1","2"])
])
def test_multiple_native_filters_reach_site(monkeypatch,site,field,expected):
    class Called(Exception):
        pass

    def read(method,url,**kw):
        params=kw.get("json") or kw["params"]
        assert params.get("condition",params)[field] == expected
        raise Called()
    monkeypatch.setattr("job_agent.enterprise.read",read)
    monkeypatch.setattr("job_agent.enterprise.public_page",lambda site, params: read("GET",site,params=params))
    monkeypatch.setattr("job_agent.xiaohongshu.call",read)
    url=multi_url(site,[("1","设计","1"),("2","开发","2")])
    with pytest.raises(Called):
        fetch_page(PageRequest(listUrl=url,page=1,offset=0))


def test_browser_category_controls(monkeypatch):
    from job_agent.enterprise_categories import categories
    from job_agent.enterprise_catalog import options
    fixtures = {
        "microsoft": [{"name":"DATA CENTER","value":"data center"},
                      {"name":"RESEARCH, APPLIED, & DATA SCIENCES","value":"research, applied, & data sciences"}],
        "bytedance": [{"name":"研发","id":"1","children":[{"id":"2","name":"测试"}]}],
        "alibaba": [{"name":"技术类","codes":"111,222"}],
    }
    monkeypatch.setattr("job_agent.enterprise_categories._browser_options", fixtures.get)
    assert categories("bytedance")[0]["codes"]=="1,2"
    assert categories("alibaba")[0]["codes"]=="111,222"
    settings = {c["id"]:c for c in options()["companies"]}
    assert not settings["alibaba"]["supported"] and settings["alibaba"]["categoryMode"]=="checkbox"
    assert settings["netease"]["categoryMode"]=="radio"
    def public_page(site,params):
        assert params["filter_profession"] == [x["value"] for x in fixtures["microsoft"]]
        return {"positions":[],"count":0}
    monkeypatch.setattr("job_agent.enterprise.public_page",public_page)
    url=multi_url("microsoft",[(x["id"],x["name"],x["codes"]) for x in categories("microsoft")])
    assert fetch_page(PageRequest(listUrl=url,page=1,offset=0))["jobs"]==[]


def test_public_list_multicity_and_category_fallback(monkeypatch):
    def load(site, params):
        assert site=="bytedance" and params["offset"]==20
        assert params["location_code_list"]==["CT_125"]
        return {"count":22,"job_post_list":[
            {"id":"1","title":"测试岗位","job_function":{},"job_category":{"name":"后端"},
             "city_list":[{"name":"北京"},{"name":"上海"}]},
            {"id":"2","title":"测试岗位","city_info":{"name":"北京"}}]}
    monkeypatch.setattr("job_agent.enterprise.public_page",load)
    url=multi_url("bytedance",[("1","后端","1"),("2","大数据","2")])
    result=fetch_page(PageRequest(listUrl=url,page=2,offset=20))
    assert result["nextOffset"]==22 and not result["hasNext"]
    job,=result["jobs"]
    assert job["category"]=="后端" and job["city"]=="北京、上海"
    with pytest.raises(EnterpriseError,match="偏移"):
        fetch_page(PageRequest(listUrl=url,page=2,offset=1))


def test_baidu_city_list_starts_at_filtered_page_one(monkeypatch):
    requests=[]
    def read(city,page):
        requests.append((city,page))
        size=10 if page==1 else 1
        return {"total":11,"list":[
            {"postId":f"demo-{page}-{i}","name":"合成岗位","workPlace":"上海市"}
            for i in range(size)]}
    monkeypatch.setattr("job_agent.baidu_browser.browser.read",read)
    url=list_url("baidu","上海","不限")
    first=fetch_page(PageRequest(listUrl=url,page=1,offset=0))
    assert first["hasNext"] and first["nextOffset"]==10 and len(first["jobs"])==10
    result=fetch_page(PageRequest(listUrl=url,page=2,offset=10))
    assert not result["hasNext"] and result["nextOffset"]==result["sourceTotal"]==11
    with pytest.raises(EnterpriseError,match="偏移"):
        fetch_page(PageRequest(listUrl=url,page=2,offset=1))
    assert requests==[("上海",1),("上海",2)]


def test_baidu_rejects_stale_browser_page(monkeypatch):
    from job_agent.baidu_browser import BaiduBrowser
    from io import BytesIO
    from types import SimpleNamespace
    worker=BaiduBrowser()
    worker.city,worker.page="上海",1
    worker.process=SimpleNamespace(
        poll=lambda:None, wait=lambda timeout:0, stdin=BytesIO(),
        stdout=BytesIO(b'{"page":1,"total":10,"list":[]}\n'))
    monkeypatch.setattr("job_agent.baidu_browser.select.select", lambda *a:([1],[],[]))
    with pytest.raises(EnterpriseError,match="第 2 页"):
        worker.read("上海",2)
    assert worker.process is None
