import test from 'node:test';
import assert from 'node:assert/strict';
import {Client} from '@modelcontextprotocol/sdk/client/index.js';
import {StdioClientTransport} from '@modelcontextprotocol/sdk/client/stdio.js';
import {fileURLToPath} from 'node:url';
test('MCP exposes Xiaohongshu read-only tools only',async()=>{
 const client=new Client({name:'test',version:'1'});
 try{
  await client.connect(new StdioClientTransport({command:process.execPath,args:[fileURLToPath(new URL('./server.mjs',import.meta.url))]}));
  const {tools}=await client.listTools();assert.deepEqual(tools.map(t=>t.name).sort(),['xiaohongshu_job_detail','xiaohongshu_search_jobs']);
 }finally{await client.close();}
});
