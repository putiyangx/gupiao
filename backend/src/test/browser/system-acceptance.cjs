// Run after `gradle -p backend installDist`; uses a new temporary account/database.
const {chromium}=process.env.CODEX_PRIMARY_RUNTIME_NODE_MODULES ? require(process.env.CODEX_PRIMARY_RUNTIME_NODE_MODULES+'/playwright') : require('playwright');
const {spawn}=require('node:child_process');
const fs=require('node:fs'); const path=require('node:path'); const crypto=require('node:crypto'); const assert=require('node:assert/strict');
const repo=path.resolve(__dirname,'../../../..');
const out=fs.mkdtempSync(path.join(require('node:os').tmpdir(),'trading-system-qa-'));
const port=23000+Math.floor(Math.random()*5000);const origin='http://127.0.0.1:'+port;
const password=crypto.randomBytes(24).toString('hex');fs.writeFileSync(out+'/password.txt',password,{mode:0o600});
const db=out+'/run-'+Date.now()+'.db';const log=fs.openSync(out+'/server.log','w');
const server=spawn(repo+'/backend/build/install/ashare-server/bin/ashare-server',[],{cwd:repo,env:{...process.env,DB_PATH:db,ADMIN_PASSWORD_FILE:out+'/password.txt',BIND_HOST:'127.0.0.1',PORT:String(port),COOKIE_SECURE:'false'},stdio:['ignore',log,log]});
const pause=ms=>new Promise(r=>setTimeout(r,ms));
const bj=ms=>new Date(ms+8*3600000).toISOString().slice(0,19);
let browser;
(async()=>{
  for(let i=0;i<80;i++){try{if((await fetch(origin+'/healthz')).ok)break;}catch{}await pause(250);if(i===79)throw Error('server not ready');}
  browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE,args:['--no-sandbox']});
  const page=await browser.newPage({viewport:{width:1440,height:1000}});const errors=[];page.on('pageerror',e=>errors.push(e.message));
  await page.goto(origin+'/admin/login');await page.locator('[name=username]').fill('admin');await page.locator('[name=password]').fill(password);
  await Promise.all([page.waitForURL('**/admin'),page.locator('form button').click()]);
  const request=async(endpoint,body)=>{
    const csrf=await page.locator('meta[name=csrf-token]').getAttribute('content');
    const r=body===undefined ? await page.request.get(origin+endpoint) : await page.request.post(origin+endpoint,{data:body,headers:{'X-CSRF-Token':csrf}});
    const data=await r.json();if(!r.ok())throw Error(endpoint+' '+r.status()+': '+JSON.stringify(data));return data;
  };
  const system=async()=>{await page.goto(origin+'/admin?tab=system&mode=PAPER');await page.waitForLoadState('networkidle');};
  const save=async(endpoint,values,key)=>{
    const selector=`form[data-endpoint="/api/v1/${endpoint}"]`+(key?`[data-draft-key="${key}"]`:'');const form=page.locator(selector);
    await form.evaluate(el=>{for(let d=el.closest('details');d;d=d.parentElement?.closest('details'))d.open=true;});
    for(const[name,value]of Object.entries(values)){
      const field=form.locator(`[name="${name}"]`);const type=await field.getAttribute('type');
      if(type==='checkbox')await field.setChecked(!!value);
      else if(await field.evaluate(el=>el.tagName)==='SELECT')await field.selectOption(String(value));else await field.fill(type==='datetime-local' ? String(value).replace(/:00$/,'') : String(value));
    }
    const response=page.waitForResponse(r=>r.url()===origin+'/api/v1/'+endpoint&&r.request().method()==='POST');
    const navigation=page.waitForNavigation({waitUntil:'domcontentloaded'});
    await form.locator('button[type=submit]').click();const r=await response;
    if(!r.ok())throw Error('UI '+endpoint+' '+r.status()+': '+await r.text());await navigation;await page.waitForLoadState('networkidle');
  };
  await system();
  await save('system/rules',{version:'qa-forward-v1',title:'合成验收规则',entryRule:'示例入场',exitRule:'示例退出',sizingRule:'共用总风险预算',costRule:'记录实际费用',validationStart:bj(Date.now()-5000)});
  const planBody={clientId:'qa-plan',mode:'PAPER',symbol:'600000',name:'合成验收公司',method:'qa-forward-v1',rationale:'入场前写下的业务依据',invalidation:'预定反证成立时退出',entryPrice:'10',stopPrice:'9',plannedShares:200,riskBudget:'250',evidence:'合成验收材料',targetPrice:'12'};
  const planId=(await request('/api/v1/journal/plans',planBody)).id;
  await system();
  await save('system/research',{symbol:'600000',name:'合成验收公司',business:'用于验收的虚构主营说明',whyNow:'核查一条新的经营信息',counterEvidence:'现金流仍需核对',invalidation:'核对后信息不成立',sourceUrl:'https://www.sse.com.cn/disclosure/listedinfo/announcement/',sourceAt:'2026-10-01T10:00:00',sourceKind:'PUBLISHED',discovery:'GAINERS',entryCondition:'已有版本规定的价格区间',withinPlan:'NO',action:'OBSERVE',sector:'行业甲',themes:'红利,金融',planId});
  let s=await request('/api/v1/system?mode=PAPER');assert.equal(s.research.length,1);assert.equal(s.research[0].input.action,'OBSERVE');
  await save('system/decisions',{thesisValid:'UNKNOWN',newEvidence:'暂时没有新证据',sourceUrl:'',invalidationTriggered:'NO',wouldEnterNow:'UNKNOWN',decision:'REASSESS',adherence:'FOLLOW',reason:'暂不交易，继续核查'},'decision-'+planId);
  await save('system/signals',{ruleVersion:'qa-forward-v1',symbol:'600000',signalAt:bj(Date.now()-1000),phase:'VALIDATION',regime:'RANGE',status:'PENDING',reason:'先完整登记候选信号',planId});
  await pause(1100);
  const buyAt=Date.now()-100;
  const fill1=(await request(`/api/v1/journal/plans/${planId}/fills`,{clientId:'buy1',side:'BUY',quantity:100,price:'10',fees:null,executedAt:buyAt,note:'同一委托第一次成交'})).id;
  const fill2=(await request(`/api/v1/journal/plans/${planId}/fills`,{clientId:'buy2',side:'BUY',quantity:100,price:'10',fees:'1',executedAt:buyAt+1,note:'同一委托第二次成交'})).id;
  await system();
  await save('system/orders',{fillIds:`${fill1},${fill2}`,orderKey:'buy-order-1',kind:'ENTRY',origin:'PLANNED',reason:'同一委托的两笔真实成交'},'order-'+planId);
  s=await request('/api/v1/system?mode=PAPER');assert.equal(s.frequency.orderCount,1);assert.equal(s.frequency.unknownFeeCount,1);assert.equal(s.signals[0].status,'TAKEN');assert.equal(s.signals[0].retrospective,false);
  await save('system/portfolios',{asOf:bj(Date.now()-1000),equity:'10000',cash:'7000',positions:`600000,合成验收公司,行业甲,红利/金融,200,10,9,5,${planId}\n000001,外部持仓,行业乙,金融,100,10,,0,`,proposedBuy:'600001,拟买入,行业甲,红利,100,10,9,5,',fullAccountConfirmed:true});
  s=await request('/api/v1/system?mode=PAPER');assert.equal(s.portfolios[0].before.unknownRiskCount,1);assert.equal(s.portfolios[0].before.unplannedCount,1);assert.equal(s.portfolios[0].after.cash,'5995.00');
  assert.ok(await page.locator('#portfolio').getByText('外部持仓',{exact:false}).count());
  // Verify server conflict is shown accurately, preserving the same draft, and stale ledger requires an explicit acknowledgement.
  const d=page.locator(`form[data-draft-key="decision-${planId}"]`);
  await d.evaluate(el=>{el.closest('details').open=true;el.closest('details').parentElement.closest('details').open=true;});
  await d.locator('[name=reason]').fill('这是必须保留的检查草稿');
  await request(`/api/v1/journal/plans/${planId}/fills/${fill1}/fees`,{clientId:'fee-check',fees:'1',reason:'核对费用'});
  await page.reload();await page.waitForLoadState('networkidle');
  const restored=page.locator(`form[data-draft-key="decision-${planId}"]`);
  assert.equal(await restored.locator('[name=reason]').inputValue(),'这是必须保留的检查草稿');
  assert.equal(await restored.locator('button[type=submit]').isDisabled(),true);
  await restored.locator('[data-ack-review]').click();assert.equal(await restored.locator('button[type=submit]').isDisabled(),false);
  await save('system/decisions',{},'decision-'+planId);
  // A separate historical record exercises the fixed post-exit window and process-first UI.
  const oldId=(await request('/api/v1/journal/plans',{...planBody,clientId:'old-plan',symbol:'600001',name:'历史补录示例',plannedShares:100})).id;
  await request(`/api/v1/journal/plans/${oldId}/fills`,{clientId:'old-buy',side:'BUY',quantity:100,price:'10',fees:'1',executedAt:Date.parse('2026-06-15T10:00:00+08:00'),note:'事后补录'});
  await request(`/api/v1/journal/plans/${oldId}/fills`,{clientId:'old-sell',side:'SELL',quantity:100,price:'11',fees:'1',executedAt:Date.parse('2026-06-16T10:00:00+08:00'),note:'事后补录'});
  await system();assert.equal(await page.locator(`form[data-draft-key="followup-${oldId}"]`).count(),0);
  await page.goto(origin+'/admin?tab=coach&mode=PAPER');
  const card=page.locator(`[data-plan-id="${oldId}"]`);assert.equal(await card.locator('.coach-result').count(),0);
  await save(`journal/plans/${oldId}/review`,{followedPlan:'YES',lesson:'先核对当时依据与执行',nextRule:'继续保持事前登记'});
  await system();let date=new Date('2026-06-16T00:00:00Z'),points=[];
  while(points.length<21){if(date.getUTCDay()!==0&&date.getUTCDay()!==6)points.push([date.toISOString().slice(0,10),points.length===20?'11':'10',points.length===20?'4080':'4000'].join(','));date.setUTCDate(date.getUTCDate()+1);}
  await save('system/followups',{sourceUrl:'https://www.sse.com.cn/market/price/',points:points.join('\n'),samePriceBasisConfirmed:true,consecutiveSessionsConfirmed:true},'followup-'+oldId);
  s=await request('/api/v1/system?mode=PAPER');assert.equal(s.followups[0].stockReturnPct,'10.00');assert.equal(s.followups[0].excessPct,'8.00');
  const lab=page.locator('form[data-endpoint="/api/v1/lab/run"]');await lab.evaluate(el=>el.closest('details').open=true);
  await lab.locator('[data-lab-example]').click();assert.equal(await lab.locator('[name=instrument]').inputValue(),'SYNTHETIC');
  await save('lab/run',{rawPricesConfirmed:true,sessionsConfirmed:true});
  const runs=await request('/api/v1/lab');assert.equal(runs.recentRuns.length,1);const result=runs.recentRuns[0].results;assert.equal(result.length,5);
  assert.equal(result.find(x=>x.variant==='TRAILING_EXIT').initialTarget,null);
  const split=result.find(x=>x.variant==='SPLIT_ENTRY');assert.equal(split.events.filter(x=>x.type==='BUY').length,2);assert.ok(Number(split.plannedRisk)<=500);
  await page.locator('#lab > details').last().evaluate(el=>el.open=true);
  await page.screenshot({path:out+'/desktop.png',fullPage:true});
  await page.setViewportSize({width:390,height:844});await page.screenshot({path:out+'/mobile.png',fullPage:true});
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true);
  await page.goto(origin+'/admin?tab=system&mode=LIVE');assert.equal(await page.locator('#lab').count(),0);
  const live=await request('/api/v1/system?mode=LIVE');assert.equal(live.research.length,0);assert.equal(live.signals.length,0);assert.equal(live.portfolios.length,0);
  assert.deepEqual(errors,[]);
  fs.writeFileSync(out+'/result.json',JSON.stringify({passed:true,research:s.research.length,decisions:s.decisions.length,orders:s.frequency.orderCount,unknownFees:s.frequency.unknownFeeCount,portfolio:s.portfolios[0].after,followup:s.followups[0].excessPct,lab:result.map(x=>({variant:x.variant,status:x.status,shares:x.sharesBought,risk:x.plannedRisk,net:x.realizedPnl})),browserErrors:errors},null,2));
  console.log('Artifacts:',out);
  console.log('PASS: research, immutable rule, signal/fills, order grouping/costs, portfolio, stale draft, process review, fixed20 followup, five lab variants, mobile layout, mode isolation.');
})().catch(e=>{console.error(e.stack);process.exitCode=1;}).finally(async()=>{if(browser)await browser.close();server.kill('SIGTERM');fs.closeSync(log);fs.rmSync(out+'/password.txt',{force:true});});
