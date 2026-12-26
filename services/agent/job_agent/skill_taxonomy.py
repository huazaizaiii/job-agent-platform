import re

ALIASES = {
 'java':['java'], 'python':['python'], 'sql':['sql'], 'spark':['spark'], 'flink':['flink'],
 'kafka':['kafka'], 'airflow':['airflow'], 'milvus':['milvus'], 'langgraph':['langgraph'],
 'spring':['spring','spring boot','springboot','spring cloud','springcloud'],
 'docker':['docker'], 'kubernetes':['kubernetes','k8s'], 'go':['golang','go'], 'c++':['c++'],
 'javascript':['javascript'], 'typescript':['typescript'], 'react':['react'], 'vue':['vue','vue.js'],
 'mysql':['mysql'], 'postgresql':['postgresql','postgres'], 'redis':['redis'], 'mongodb':['mongodb'],
 'elasticsearch':['elasticsearch','elastic search'], 'hadoop':['hadoop'], 'hive':['hive'],
 'hbase':['hbase'], 'clickhouse':['clickhouse'], 'iceberg':['iceberg'], 'hudi':['hudi'], 'doris':['doris'],
 'pytorch':['pytorch'], 'tensorflow':['tensorflow'], 'langchain':['langchain'],
 'rag':['rag','检索增强生成'], 'agent':['agent','智能体'], 'llm':['llm','大语言模型','大模型'],
 '向量检索':['向量检索','向量数据库','vector search'], '微服务':['微服务','microservices'],
 '分布式系统':['分布式','distributed systems'], '数据仓库':['数据仓库','数仓','data warehouse'],
 '数据管道':['数据管道','数据pipeline','data pipeline','etl'],
 '实时计算':['实时计算','流式处理','stream processing'], '提示词工程':['提示词','prompt engineering'],
 '模型训练':['模型训练','模型微调','fine-tuning','finetuning'],
 '机器学习':['机器学习','machine learning'], '深度学习':['深度学习','deep learning'],
 'linux':['linux'], 'git':['git'], 'jenkins':['jenkins'], 'rabbitmq':['rabbitmq'],
 'grpc':['grpc'], 'mybatis':['mybatis','ibatis'], 'jvm':['jvm'], '并发编程':['多线程','并发编程']}
RESPONSIBILITIES={
 '后端研发':['后端','服务端','backend','server-side'],
 '数据平台建设':['数据平台','数据基础设施','data platform','data infrastructure'],
 '数据治理':['数据治理','数据质量','元数据','data governance'],
 '架构设计':['架构设计','系统架构','架构演进','architecture design'],
 '性能与稳定性':['性能优化','稳定性','高可用','高并发','performance optimization'],
 '检索与推荐':['搜索系统','检索系统','推荐系统','搜广推','信息检索'],
 '智能体开发':['agent','智能体'], '模型研发':['算法研发','模型训练','模型微调','机器学习','深度学习'],
 '前端研发':['前端','frontend','front-end']}
DOMAINS={'广告业务':['广告','营销','advertising'], '电商业务':['电商','商家经营','电子商务','e-commerce'],
 '金融支付':['支付','金融','信贷','风控','payment'], '直播业务':['直播','流媒体'],
 '推荐业务':['推荐系统','搜广推','个性化推荐'], '企业信息化':['cmdb','企业信息化','主数据']}

def spans(text, aliases):
 for alias in aliases:
  pattern=(r'(?<![a-zA-Z0-9_])'+re.escape(alias)+r'(?![a-zA-Z0-9_])') if re.search('[a-zA-Z]',alias) else re.escape(alias)
  yield from re.finditer(pattern,text,re.I)

def negative(text, match):
 before=re.split(r'[，,；;。\n]|但是|但',text[:match.start()])[-1][-16:]
 return bool(re.search(r'未使用|未接触|未获得|未掌握|不懂|没用过|从未|不熟悉|没有|尚无|缺乏|不会|不具备|无$|no experience (?:with|in)?\s*$',before,re.I))

def extract_skills(text):
 return [name for name,aliases in ALIASES.items() if any(not negative(text,m) for m in spans(text,aliases))]
