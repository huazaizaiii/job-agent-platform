"""Versioned, evidence-based heuristic; weights are product choices, not an industry standard."""
import re
from .skill_taxonomy import ALIASES, RESPONSIBILITIES, DOMAINS, spans, negative, extract_skills

VERSION="evidence_v2"
WEIGHTS={"skills":35,"responsibilities":30,"seniority":20,"domain":10,"preferred":5}
NAMES={"skills":"核心技术","responsibilities":"职责经历","seniority":"岗位资历","domain":"业务领域","preferred":"优先条件"}
ACTION=re.compile(r"负责|主导|建设|构建|开发|实现|落地|优化|设计|上线|维护|使用|承担|搭建|带领|管理|built|developed|implemented|led",re.I)
DEPTH=re.compile(r"主导|优化|调优|原理|内核|源码|架构|吞吐|延迟|亿|百万|tps|qps|毫秒",re.I)
PREFERRED=re.compile(r"优先|加分|更佳|preferred|nice.to.have|a plus",re.I)
MANDATORY=re.compile(r"必须|必备|务必|硬性|must|required|mandatory",re.I)

def lines(text):
    return [s.strip() for s in re.split(r"[\n；;。]+",text) if s.strip()][:150]

def evidence_for(resume_lines,terms,vocabulary,deep=False):
    positive=[];negated=[];partial=[]
    for original in resume_lines:
        for line in re.split(r"[，,]|但是|但", original):
            for term in terms:
                hits=list(spans(line,vocabulary.get(term,[term])))
                if not hits:continue
                if all(negative(line,m) for m in hits):negated.append(line);continue
                if ACTION.search(line) and (not deep or DEPTH.search(line)):positive.append(line)
                else:partial.append(line)
    if positive:return "meets",list(dict.fromkeys(positive))[:2],"简历有相关实践描述；不等于已验证熟练程度。"
    if partial:return "partial",list(dict.fromkeys(partial))[:2],"提及相关能力，但实践或深度证据不足。"
    if negated:return "not_met",list(dict.fromkeys(negated))[:2],"简历明确表述缺少相关经验。"
    return "not_evidenced",[],"简历未体现，不能据此认定不具备。"

def assess(job,resume_text,experience_years=None):
    resume_lines=lines(resume_text);requirements=[];seen=set();strengths={}
    def add(category,quote,terms,vocabulary,importance="standard",deep=False):
        key=(category,tuple(terms))
        if key in seen:
            previous=next(r for r in requirements if r["category"]==category and tuple(r["terms"])==tuple(terms))
            if ({"preferred":0,"standard":1,"must":2}[importance],int(deep)) <= strengths[key]:return
            requirements.remove(previous)
        seen.add(key)
        strengths[key]=({"preferred":0,"standard":1,"must":2}[importance],int(deep))
        status,evidence,reason=evidence_for(resume_lines,terms,vocabulary,deep)
        requirements.append(dict(category=category,importance=importance,requirement=quote[:500],
            terms=terms,status=status,resume_evidence=evidence,reason=reason))
    in_qualifications=False
    unassessed=[]
    clauses=[clause.strip() for line in lines(job.description) for clause in re.split(r"[，,]",line) if clause.strip()]
    for line in clauses:
        if line.lower() in ("任职资格","任职要求","职位要求","requirements","qualifications"):
            in_qualifications=True;continue
        if line.lower() in ("工作职责","岗位职责","职位描述","responsibilities"):
            in_qualifications=False;continue
        before_count=len(requirements)
        preferred=bool(PREFERRED.search(line))
        importance="preferred" if preferred else "must" if MANDATORY.search(line) or in_qualifications else "standard"
        skills=extract_skills(line)
        if skills:
            category="preferred" if preferred else "skills"
            alternative=bool(re.search(r"至少一种|任一|任意一种|其中一种|之一|或|/|one of|at least one",line,re.I))
            deep=bool(re.search(r"精通|深入|熟练掌握|expert",line,re.I))
            if alternative:add(category,line,skills,ALIASES,importance,deep)
            else:
                for skill in skills:add(category,line,[skill],ALIASES,importance,deep)
        if not preferred:
            for name,aliases in RESPONSIBILITIES.items():
                if any(spans(line,aliases)):add("responsibilities",line,[name],RESPONSIBILITIES,importance)
            for name,aliases in DOMAINS.items():
                if any(spans(line,aliases)):add("domain",line,[name],DOMAINS,importance)
        years=re.search(r"(\d{1,2})\s*年(?:以上|及以上)|(?:至少|不少于)\s*(\d{1,2})\s*年",line)
        if years and ("seniority",line) not in seen:
            seen.add(("seniority",line));needed=int(years[1] or years[2]);scoped=extract_skills(line)
            candidates=[]
            for resume_line in [c for line in resume_lines for c in re.split(r"[，,]",line)]:
                match=re.search(r"(\d{1,2})\s*年",resume_line)
                if match and (not scoped or set(scoped)&set(extract_skills(resume_line))):
                    candidates.append((int(match[1]),resume_line))
            if candidates:
                duration,quote=max(candidates,key=lambda x:x[0]);status="meets" if duration>=needed else "partial"
                evidence=[quote];reason="相关年限依据简历明示内容，可能未覆盖完整经历。"
            elif not scoped and experience_years is not None:
                status="meets" if experience_years>=needed else "not_met";evidence=[]
                reason=f"依据用户填写的总工作年限{experience_years}年，不推断特定技术年限。"
            else:status="not_evidenced";evidence=[];reason="缺少相关年限证据，未用总工龄代替专项经验。"
            requirements.append(dict(category="preferred" if preferred else "seniority",importance=importance,
                requirement=line[:500],terms=[f"至少{needed}年相关经验"],status=status,resume_evidence=evidence,reason=reason))
        if re.search(r"带领团队|团队管理|管理团队|技术负责人|技术leader|tech lead",line,re.I):
            add("seniority",line,["团队负责"],{"团队负责":["带领团队","团队管理","管理团队","技术负责人","tech lead"]},importance)
        if re.search(r"本科|硕士|博士|bachelor|master|phd",line,re.I):
            degrees=[("本科",r"本科|学士|bachelor"),("硕士",r"硕士|研究生|master"),("博士",r"博士|ph\.?d")]
            required=max((i for i,(_,p) in enumerate(degrees) if re.search(p,line,re.I)),default=0)
            known=[(i,s) for s in resume_lines for i,(_,p) in enumerate(degrees) if any(not negative(s,m) for m in re.finditer(p,s,re.I))]
            status="not_evidenced";evidence=[]
            if known:
                degree,quote=max(known,key=lambda x:x[0]);status="meets" if degree>=required else "not_met";evidence=[quote]
            key=("degree",required)
            if key not in seen:
                seen.add(key);requirements.append(dict(category="preferred" if preferred else "seniority",importance=importance,
                    requirement=line[:500],terms=[degrees[required][0]+"学历要求"],status=status,resume_evidence=evidence,
                    reason="只比较明示学历，缺失时保留待核验。"))
        recognized=bool(skills or years or re.search(r"本科|硕士|博士|bachelor|master|phd",line,re.I) or any(any(spans(line,a)) for a in [*RESPONSIBILITIES.values(),*DOMAINS.values()]))
        if not recognized and len(requirements)==before_count and in_qualifications and len(line)>4:
            unassessed.append(line[:500])
    if not requirements:
        for skill in job.skills:add("skills","来源结构化技能："+skill,[skill],ALIASES)
    values={"meets":1.0,"partial":0.5,"not_evidenced":0.0,"not_met":0.0}
    dimensions=[];weighted=0;denominator=0
    for category,weight in WEIGHTS.items():
        items=[r for r in requirements if r["category"]==category]
        weights=[2 if r["importance"]=="must" else 1 for r in items]
        score=round(100*sum(values[r["status"]]*w for r,w in zip(items,weights))/sum(weights)) if items else None
        dimensions.append(dict(category=category,name=NAMES[category],weight=weight,score=score,requirements_count=len(items)))
        if score is not None:weighted+=score*weight;denominator+=weight
    score=round(weighted/denominator) if denominator else 0
    blockers=[r["requirement"] for r in requirements if r["importance"]=="must" and r["status"] in ("not_met","not_evidenced","partial")]
    if any(r["importance"]=="must" and r["status"]=="not_met" for r in requirements):score=min(score,49)
    elif blockers:score=min(score,69)
    coverage=round(100*sum(r["status"]!="not_evidenced" for r in requirements)/len(requirements)) if requirements else 0
    broad=sum(d["requirements_count"]>0 for d in dimensions)
    confidence="high" if len(requirements)>=8 and broad>=3 and coverage>=80 else "medium" if len(requirements)>=4 and broad>=2 and coverage>=50 else "low"
    if unassessed:
        score=min(score,85)
        confidence="low" if len(unassessed)>len(requirements) else "medium" if confidence=="high" else confidence
    if confidence=="low":score=min(score,60)
    unknown=sum(r["status"]=="not_evidenced" for r in requirements)
    evidence=list(dict.fromkeys(q for r in requirements for q in r["resume_evidence"]))[:8]
    job_skills=set(extract_skills(job.description)) or set(job.skills)
    resume_skills=set(extract_skills(resume_text));matched=sorted(job_skills&resume_skills);gaps=sorted(job_skills-resume_skills)
    explanation=f"按核心技术、职责经历、岗位资历、业务领域和优先条件评估，共识别{len(requirements)}项要求，其中{unknown}项简历未体现。分数衡量材料支持程度，不是能力定论或录用概率。"
    if unassessed:explanation+=f" 另有{len(unassessed)}项要求尚未自动评估，最高85分。"
    if blockers:explanation+=" 必需条件存在缺失或待核验项。"
    if confidence=="low":explanation+=" 可评估信息较少，限制最高60分。"
    return dict(score=score,matched_skills=matched,gaps=gaps,evidence=evidence,matching_version=VERSION,
        skill_coverage=round(100*len(matched)/len(job_skills)) if job_skills else 0,confidence=confidence,
        evidence_coverage=coverage,unassessed_requirements=unassessed,dimensions=dimensions,requirements=requirements,blockers=blockers,explanation=explanation)
