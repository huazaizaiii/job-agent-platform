import test from 'node:test';import assert from 'node:assert/strict';import {chromium} from 'playwright';import {extractPortal} from '../../apps/web/public/boss-extension/portals.js';
test('portal cards preserve salary, exclude account sections, and stop at verification',async()=>{
 const b=await chromium.launch({channel:'chrome',headless:true});try{
  const p=await b.newPage();
  for(const source of ['zhaopin','liepin']){
   const url=source==='zhaopin'?'https://www.zhaopin.com/sou/jl801/kwJava':'https://www.liepin.com/zhaopin/?city=020&key=Java';
   const job=source==='zhaopin'?'https://jobs.zhaopin.com/CC123.htm':'https://www.liepin.com/job/123.shtml';
   await p.route('**/*',r=>r.fulfill({contentType:'text/html; charset=utf-8',body:`<aside>ACCOUNT_SECRET</aside><li><a class="job-title" href="${job}">Java工程师</a><a class="company-name" href="https://company.example/">测试公司</a><span class="job-area">上海</span><span class="salary">35-60K·15薪</span><p>5-10年 Java SQL</p></li>`}));
   await p.goto(url);const result=await p.evaluate(extractPortal);assert.equal(result.jobs.length,1);assert.equal(result.jobs[0].salary,'35-60K·15薪');assert.ok(!result.jobs[0].text.includes('ACCOUNT_SECRET'));
   await p.setContent('Security Verification');assert.equal((await p.evaluate(extractPortal)).jobs.length,0);await p.unroute('**/*');
  }
 }finally{await b.close()}
});
