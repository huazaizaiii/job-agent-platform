// Private stdin/stdout bridge; no listening socket and no credential export.
const {chromium}=require('playwright-core');
const readline=require('node:readline');
let context=null;
const pages=new Map();
async function execute(command){
  switch(command.action){
    case 'start':
      context=await chromium.launchPersistentContext(command.profile,{channel:'chrome',headless:false,viewport:null});
      context.on('close',()=>{context=null;pages.clear();});
      return {};
    case 'open': {
      if(!context)throw Error('closed');
      const page=await context.newPage();pages.set(command.id,page);
      await page.goto(command.url,{waitUntil:'domcontentloaded',timeout:20000});return {};
    }
    case 'bossDiagnostics':return require('./boss-collector.cjs').diagnostics(context);
    case 'bossCollect':return await require('./boss-collector.cjs').collectStep(context,command.input);
    case 'contextStatus':return {closed:context===null};
    case 'pageStatus':return {closed:!pages.has(command.id)||pages.get(command.id).isClosed()};
    case 'focus':if(pages.has(command.id))await pages.get(command.id).bringToFront();return {};
    case 'closePage':if(pages.has(command.id)){await pages.get(command.id).close();pages.delete(command.id);}return {};
    case 'request': {
      if(!context)throw Error('closed');
      const response=await context.request.fetch(command.url,{method:command.method,
        params:command.params,data:command.data,headers:command.headers,timeout:10000,maxRedirects:0});
      try{
        const body=await response.body();if(body.length>4000000)throw Error('response too large');
        const headers=Object.fromEntries(Object.entries(response.headers()).filter(([key])=>!['set-cookie','authorization','proxy-authorization'].includes(key.toLowerCase())));
        return {status:response.status(),headers,body:body.toString('base64')};
      }finally{await response.dispose();}
    }
    case 'shutdown':if(context)await context.close();return {};
    default:throw Error('unsupported');
  }
}
(async()=>{
  for await(const line of readline.createInterface({input:process.stdin,crlfDelay:Infinity})){
    try{const command=JSON.parse(line);const data=await execute(command);process.stdout.write(JSON.stringify({ok:true,data})+'\n');}
    catch{process.stdout.write(JSON.stringify({ok:false,message:'Browser operation failed'})+'\n');}
  }
  if(context)await context.close();
})().catch(()=>process.exitCode=1);
