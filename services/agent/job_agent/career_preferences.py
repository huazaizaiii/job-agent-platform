"""Local job-direction preference, independent of evidence match scores."""
import re
from .skill_taxonomy import extract_skills,spans,negative,ALIASES
BIG_DATA={"spark","flink","hadoop","hive","hbase","iceberg","hudi","clickhouse","doris","数据仓库","实时计算"}
LABELS=["Java + 大数据开发","数据开发 / Java开发","其他岗位方向"]

def signals(text):
    def positive(match):
        before=re.split(r"[，,；;。\n]",text[:match.start()])[-1][-24:]
        return not negative(text,match) and not re.search(r"不要求|不需要|无需|无须|不涉及|不包含|无需掌握|not required",before,re.I)
    skills={skill for skill in extract_skills(text) if any(positive(m) for m in spans(text,ALIASES[skill]))}
    explicit=any(positive(m) for m in spans(text,["大数据","big data"]))
    data=bool(skills&BIG_DATA) or explicit
    return "java" in skills,data,sorted(skills&BIG_DATA)

def applies(resume):
    java,data,_=signals(resume)
    return java and data

def classify(job):
    # Do not trust imported skill tags without corresponding positive textual evidence.
    text=job.title+"\n"+job.description
    java,data,terms=signals(text)
    data_role=data or bool(re.search(r"数据开发|数据工程师|数据平台|data engineer",text,re.I))
    tier=0 if java and data else 1 if java or data_role else 2
    evidence=(["Java"] if java else [])+terms
    if data and not terms:evidence.append("大数据")
    label=LABELS[tier]+("（摘要线索，待核验）" if not job.full_description else "")
    return tier,label,evidence
