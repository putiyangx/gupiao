const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');

function script() {
  const context=vm.createContext({document:{addEventListener(){}},Date,JSON,Error});
  vm.runInContext(fs.readFileSync(path.join(__dirname,'../../main/resources/starter.js'),'utf8'),context);
  return context;
}
function assessment(extra={}) {
  return {version:'starter-trend-v0.1',status:'READY',checkedAt:1000,expiresAt:301000,
    planDraft:{clientId:'server-id-must-not-be-used',mode:'PAPER',symbol:'sh600000',name:'样例',method:'starter-trend-v0.1',
      rationale:'按规则检查',invalidation:'条件失效',entryPrice:'10.10',stopPrice:'9.59',targetPrice:'11.12',plannedShares:900,riskBudget:'500.00',evidence:'观察日期与来源'},...extra};
}

test('a newer assessment and an input edit both reject an older response',()=>{
  const c=script(), gate=c.newStarterGate();
  const input={symbol:'sh600000',cash:'100000',fundamentalsConfirmed:false};
  const a=gate.begin(input,'account-a/PAPER');
  const b=gate.begin({...input,symbol:'sz000001'},'account-a/PAPER');
  assert.equal(gate.matches(a,input,'account-a/PAPER'),false);
  assert.equal(gate.matches(b,{...input,symbol:'sz000001'},'account-a/PAPER'),true);
  gate.invalidate();
  assert.equal(gate.matches(b,{...input,symbol:'sz000001'},'account-a/PAPER'),false);
});

test('a changed checklist, account, or mode cannot reuse an assessment',()=>{
  const gate=script().newStarterGate();
  const input={symbol:'sh600000',fundamentalsConfirmed:false};
  const ticket=gate.begin(input,'a/PAPER');
  assert.equal(gate.matches(ticket,{...input,fundamentalsConfirmed:true},'a/PAPER'),false);
  assert.equal(gate.matches(ticket,input,'b/PAPER'),false);
  assert.equal(gate.matches(ticket,input,'a/LIVE'),false);
});

test('changing the stock clears confirmations made for the previous company',()=>{
  const c=script();
  const form={elements:[{name:'fundamentalsConfirmed',checked:true},{name:'tradabilityConfirmed',checked:true}]};
  c.starterResetChecks(form,'cash');
  assert.equal(form.elements[0].checked,true);
  c.starterResetChecks(form,'symbol');
  assert.equal(form.elements[0].checked,false);
  assert.equal(form.elements[1].checked,false);
});

test('only a current PAPER result can prefill a plan and server identity is ignored',()=>{
  const c=script();
  const values=c.starterDraftValues(assessment(),2000);
  assert.equal(values.mode,'PAPER');
  assert.equal(values.entryPrice,'10.10');
  assert.equal(values.plannedShares,900);
  assert.equal(values.clientId,undefined);
  assert.throws(()=>c.starterDraftValues(assessment(),301001));
  assert.throws(()=>c.starterDraftValues(assessment({checkedAt:40000}),1000));
  assert.throws(()=>c.starterDraftValues(assessment({status:'WAIT'}),2000));
  const live=assessment();live.planDraft.mode='LIVE';
  assert.throws(()=>c.starterDraftValues(live,2000));
});

test('assessment display escapes provider text and rejects active source URLs',()=>{
  const c=script();
  const value=assessment({name:'<img src=x onerror=alert(1)>',summary:'</p><script>x</script>',dataSource:'source',priceBasis:'raw',asOfDate:'2026-11-27',
    checks:[{key:'test',title:'<b>unsafe</b>',state:'UNKNOWN',detail:'<script>bad</script>'}],sizing:null,
    exits:[{planId:2,state:'UNKNOWN',asOfDate:'2026-11-27',reasons:['<script>exit</script>']}],
    sources:[{title:'link',url:'javascript:alert(1)',kind:'experience'}]});
  const html=c.starterAssessmentHtml(value);
  assert.ok(html.includes('&lt;script&gt;'));
  assert.ok(!html.includes('<script>'));
  assert.ok(!html.includes('href="javascript:'));
  assert.ok(!html.includes('<img'));
});
