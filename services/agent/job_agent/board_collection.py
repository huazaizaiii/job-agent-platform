"""Bounded round-robin job-board acquisition, before resume scoring."""
import time
from fastapi import HTTPException
from . import zhaopin_api,liepin_api
from .boss import Capture,normalize_captures

LIMIT=100
MAX_REQUESTS=12
DEADLINE_SECONDS=90

def collect(source,keywords,city):
    module={"zhaopin":zhaopin_api,"liepin":liepin_api}[source]
    queries=list(dict.fromkeys(keywords))[:3]
    pages={q:1 for q in queries};seen={q:set() for q in queries}
    jobs={};used=[];calls=0;start=time.monotonic();stop="官网未返回更多岗位";partial=False
    while pages and len(jobs)<LIMIT:
        for query in list(pages):
            if len(jobs)>=LIMIT:break
            if calls>=MAX_REQUESTS or time.monotonic()-start>=DEADLINE_SECONDS:
                stop="已达到本次查询预算，未遍历全部结果";partial=True;pages.clear();break
            if calls:time.sleep(1.2)
            if time.monotonic()-start>=DEADLINE_SECONDS:
                stop="已达到本次查询时间预算";partial=True;pages.clear();break
            calls+=1
            if query not in used:used.append(query)
            try:
                result=module.search(module.Query(query=query,city=city,page=pages[query]))
            except HTTPException as error:
                if not jobs:raise
                stop="后续页读取停止："+str(error.detail);partial=True;pages.clear();break
            batch=result["jobs"]
            keys={item["url"] for item in batch}
            if keys and keys<=seen[query]:
                stop="官网返回重复页，已停止重复分页";partial=True;del pages[query];continue
            seen[query].update(keys)
            for item in batch:
                if len(jobs)>=LIMIT:break
                jobs.setdefault(item["url"],item)
            if not batch or not result.get("hasMore",False):del pages[query]
            else:pages[query]+=1
    if len(jobs)>=LIMIT:stop="已达到100个去重候选上限";partial=False
    found=normalize_captures([Capture(**row) for row in jobs.values()])
    metadata={"collection_limit":LIMIT,"collection_requests":calls,"collection_stop_reason":stop,"collection_complete":not partial}
    return found,used,metadata
