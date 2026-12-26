import {Client} from '@modelcontextprotocol/sdk/client/index.js';
import {StdioClientTransport} from '@modelcontextprotocol/sdk/client/stdio.js';
import {fileURLToPath} from 'node:url';
const client=new Client({name:'jobspace-live-check',version:'1.0.0'});
const transport=new StdioClientTransport({command:process.execPath,args:[fileURLToPath(new URL('./server.mjs',import.meta.url))],env:process.env,stderr:'ignore'});
try{
 await client.connect(transport);
 console.log('tools', (await client.listTools()).tools.map(t=>t.name));
 for(const [name,args] of [['boss_status',{}],['boss_search_jobs',{keyword:'Java',city:'上海',save:true}],['boss_company_page',{save:true}],['boss_saved_jobs',{limit:2}]]){
  const result=await client.callTool({name,arguments:args});
  if(result.isError){console.log(name,'ERROR',result.content[0].text);continue;}
  const data=JSON.parse(result.content[0].text);
  console.log(name,JSON.stringify({connected:data.connected,jobs:data.received??data.jobCount??data.jobs?.length,companies:data.companyCount,pageId:data.pageId,total:data.total,coverage:data.coverage,message:data.message}));
 }
}finally{await client.close();}
