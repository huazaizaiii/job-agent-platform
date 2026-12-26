import {Server} from '@modelcontextprotocol/sdk/server/index.js';
import {StdioServerTransport} from '@modelcontextprotocol/sdk/server/stdio.js';
import {ListToolsRequestSchema,CallToolRequestSchema} from '@modelcontextprotocol/sdk/types.js';
import {BossMcp,tools} from './core.mjs';
const backend=new BossMcp();
const server=new Server({name:'jobspace-boss-mcp',version:'0.1.0'},{capabilities:{tools:{}}});
server.setRequestHandler(ListToolsRequestSchema,async()=>({tools}));
server.setRequestHandler(CallToolRequestSchema,async req=>{
 try{return {content:[{type:'text',text:JSON.stringify(await backend.call(req.params.name,req.params.arguments||{}))}]};}
 catch(error){return {isError:true,content:[{type:'text',text:String(error.message).slice(0,800)}]};}
});
const shutdown=async()=>{await server.close();backend.close();process.exit(0);};
process.on('SIGTERM',shutdown);process.on('SIGINT',shutdown);
process.stdin.on('end',()=>{backend.close();});
await server.connect(new StdioServerTransport());
