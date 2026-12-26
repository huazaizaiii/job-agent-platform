import {McpServer} from '@modelcontextprotocol/sdk/server/mcp.js';
import {StdioServerTransport} from '@modelcontextprotocol/sdk/server/stdio.js';
import {z} from 'zod';
const server=new McpServer({name:'jobspace',version:'0.3.0'});
async function call(path,body){const response=await fetch('http://127.0.0.1:8080/api'+path,{method:body?'POST':'GET',headers:{'Content-Type':'application/json'},body:body?JSON.stringify(body):undefined,signal:AbortSignal.timeout(45000)});const value=await response.json();if(!response.ok)throw new Error(value.detail||'JobSpace请求失败');return value;}
const wrap=fn=>async args=>{try{return{content:[{type:'text',text:JSON.stringify(await fn(args))}]}}catch(error){return{isError:true,content:[{type:'text',text:error.message}]}}};
server.registerTool('xiaohongshu_search_jobs',{description:'只读搜索小红书技术类社招，薪资未披露；不投递。',inputSchema:{query:z.string().max(100).default('Java'),city:z.enum(['上海','北京','杭州','深圳','不限']).default('上海'),page:z.number().int().min(1).max(100).default(1)}},wrap(({query,city,page})=>call('/searches',{source:'xiaohongshu',resume_text:'仅用于检索的默认技能文本：Java Python SQL 数据平台开发经验。',keywords:query?[query]:[],city,page,salary_upper_min_k:0,include_unknown_salary:true,include_negotiable:true,exclude_agencies:true,exclude_unknown_recruiters:true,experience_years:50})));
server.registerTool('xiaohongshu_job_detail',{description:'读取小红书官网职位的职责与任职资格，不投递。',inputSchema:{positionId:z.number().int().min(1).max(999999999999)}},wrap(({positionId})=>call('/sources/xiaohongshu/jobs/'+positionId)));
await server.connect(new StdioServerTransport());
