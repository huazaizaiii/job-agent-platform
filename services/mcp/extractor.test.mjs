import test from 'node:test';
import assert from 'node:assert/strict';
import {chromium} from 'playwright';
import {extractBossPage} from '../../apps/web/public/boss-extension/extract.js';
test('extract list, preserve unknown, avoid account data, and detect verification',async()=>{
 const b=await chromium.launch({channel:'chrome',headless:true});
 try{
  const p=await b.newPage();
  await p.route('https://www.zhipin.com/**',r=>r.fulfill({contentType:'text/html; charset=utf-8',body:`<aside>ACCOUNT_SECRET_NOT_A_JOB</aside><li class="job-card-wrapper"><a href="/job_detail/fixture.html?x=1"><span class="job-name">Java数据工程师</span></a><a href="/gongsi/fixture.html">示例公司</a><span class="job-area">上海·浦东新区</span><span class="salary">35-50K·16薪</span><p>Java Spark SQL 5-10年 本科</p></li><a href="/job_detail/missing.html">字段不完整</a>`}));
  await p.goto('https://www.zhipin.com/web/geek/jobs');
  let result=await p.evaluate(extractBossPage);assert.equal(result.jobs.length,1);assert.equal(result.jobs[0].company,'示例公司');assert.equal(result.jobs[0].salary,'35-50K·16薪');assert.equal(result.jobs[0].full_description,false);assert.ok(!result.jobs[0].text.includes('ACCOUNT_SECRET'));assert.equal(result.jobs[0].url,'https://www.zhipin.com/job_detail/fixture.html');
  await p.setContent(Array.from({length:75},(_,i)=>`<li class="job-card-wrapper"><a href="/job_detail/job${i}.html"><span class="job-name">Java工程师${i}</span></a><a href="/gongsi/company.html">示例公司</a><span class="job-area">上海</span><span class="salary">35-50K</span></li>`).join(''));
  assert.equal((await p.evaluate(extractBossPage,{maxJobs:500})).jobs.length,75,'passive sync must include jobs loaded after the first 50');
  await p.setContent('请完成验证');await assert.rejects(p.evaluate(extractBossPage));
 }finally{await b.close();}
});
