"""Resume-first planning and bounded live retrieval. Web content never controls tools."""
from collections import OrderedDict
from copy import deepcopy
from hashlib import sha256
from threading import RLock
import time
from fastapi import HTTPException
from .matching import extract_skills,eligible
from .models import SearchRequest
from .career_preferences import applies,classify
from .workflow import collect,filter_and_rank
from .boss import normalize_captures,Capture
from . import zhaopin_api,liepin_api

VERSION="roles_v2_java_bigdata"
TTL=21600
_cache=OrderedDict()
_lock=RLock()

def analyze(text):
    key=sha256((VERSION+"\0"+text).encode()).hexdigest()
    with _lock:
        hit=_cache.get(key)
        if hit and hit[0]>time.monotonic():
            _cache.move_to_end(key);return {**deepcopy(hit[1]),"cache_hit":True}
        skills=extract_skills(text)
        roles=[]
        rules=[("数据开发工程师","数据开发",{"spark","flink","airflow","hadoop","kafka","sql"},2),
               ("Java后端工程师","Java",{"java","spring","spring boot"},1),
               ("数据平台工程师","数据平台",{"spark","flink","kafka","milvus","airflow"},2),
               ("Python开发工程师","Python",{"python","fastapi","django"},1),
               ("前端开发工程师","前端",{"react","vue","typescript","javascript"},2),
               ("算法工程师","算法",{"pytorch","tensorflow","机器学习"},2)]
        for name,query,terms,minimum in rules:
            evidence=[s for s in skills if s.casefold() in terms]
            if len(evidence)>=minimum:roles.append({"name":name,"keyword":query,"evidence":evidence})
        roles=sorted(roles,key=lambda x:-len(x["evidence"]))[:3]
        if applies(text):
            big=[s for s in skills if s in {"spark","flink","hadoop","hive","数据仓库","实时计算"}]
            roles=[{"name":"Java + 大数据开发（优先）","keyword":"大数据","evidence":["java",*big]},
                   {"name":"数据开发（其次）","keyword":"数据开发","evidence":big},
                   {"name":"Java开发（其次）","keyword":"Java","evidence":["java"]}]
        keywords=[x["keyword"] for x in roles]
        if not keywords:keywords=skills[:2]
        value={"version":VERSION,"resume_hash":key,"skills":skills,"roles":roles,"keywords":keywords,
               "cache_hit":False,"expires_in_seconds":TTL,"method":"基于技能证据的规则规划；岗位方向不是录用概率。"}
        _cache[key]=(time.monotonic()+TTL,deepcopy(value));_cache.move_to_end(key)
        while len(_cache)>128:_cache.popitem(last=False)
        return value

def search(request:SearchRequest):
    if request.source not in ("enterprise","zhaopin","liepin","xiaohongshu","greenhouse"):
        raise HTTPException(400,"自动搜索只支持已配置官网与招聘网站，本轮跳过BOSS和演示数据。")
    analysis=analyze(request.resume_text)
    if not analysis["keywords"]:raise HTTPException(400,"简历中暂未识别到可检索技能，请补充实际项目与技术经历。")
    prefer=applies(request.resume_text)
    # Separate directions preserve recall. Never send "Java Spark Flink" as an AND query.
    queries=analysis["keywords"][:3 if prefer else 1 if request.source in ("zhaopin","liepin") else 2]
    jobs={};notices=[];used=[];metadata={}
    board=request.source in ("zhaopin","liepin")
    if board:
        from .board_collection import collect as collect_board
        found,used,metadata=collect_board(request.source,analysis["keywords"],request.city)
        jobs={j.id:j for j in found}
        notices.append("跨关键词分页收集最多100个去重候选，先对全部候选计算匹配度，再按条件筛选。")
    else:
        for query in queries:
            req=request.model_copy(update={"keywords":[query],"use_llm":False})
            result=collect({"request":req,"keywords":[query],"trace":[]})
            used.append(query);notices.extend(result.get("source_notices",[]))
            for job in result["jobs"]:jobs[job.id]=job
            if (sum(classify(j)[0]==0 and eligible(j,request) for j in jobs.values())>=10 if prefer else len(jobs)>=10):break
    state={"score_before_filter":board,"prefer_java_bigdata":prefer,"request":request.model_copy(update={"use_llm":False}),"skills":analysis["skills"],"keywords":used,"jobs":list(jobs.values()),
           "source_notices":list(dict.fromkeys(notices)),"trace":["按简历证据规划岗位方向；关键词逐个检索，候选去重后匹配。"],"source_total":None if board else len(jobs),"source_cache_hit":False,"source_fetched_at":max((j.fetched_at or "" for j in jobs.values()),default="") or None}
    result=filter_and_rank(state)["result"]
    result.matches=result.matches[:100 if board else 10]
    for key,value in metadata.items():setattr(result,key,value)
    if board:result.notices.append(metadata["collection_stop_reason"])
    if prefer:result.notices.append("排序先看岗位方向：Java与大数据同时涉及的岗位优先，其次数据开发或Java开发；同档再按综合证据分排序。列表摘要仅作为线索。")
    if request.source in ("zhaopin","liepin"):result.notices[0]="本次招聘网站列表摘要，完整JD需核验；未知薪资与招聘者身份不推断。"
    result.notices.append("简历分析"+("命中缓存" if analysis["cache_hit"] else "已计算")+"；岗位始终实时读取，未缓存招聘结果。")
    return result
