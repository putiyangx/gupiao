const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
function context() {
  const c = vm.createContext({document:{addEventListener(){}},Date,JSON,Number,Error,Set,Math,
    crypto:{randomUUID:()=> 'changed-id'}});
  for(const file of ['admin.js','system.js']) vm.runInContext(fs.readFileSync(path.join(__dirname,'../../main/resources',file),'utf8'),c);
  return c;
}
const f=(name,value,codec)=>({name,value,type:'textarea',dataset:{codec}});
test('position CSV keeps money exact, unknown stops null, zero fees explicit and de-duplicates theme labels',()=>{
  const c=context();
  const p=c.parseSystemField(f('positions','600000,测试,银行,红利/金融/红利,100,10.01,,0,','positions'))[0];
  assert.equal(p.price,'10.01'); assert.equal(p.stopPrice,null); assert.equal(p.feesBuffer,'0'); assert.equal(p.planId,null);
  assert.deepEqual(Array.from(p.themes),['红利','金融']); assert.equal(p.shares,100);
});
test('CSV import handles quoted commas and rejects extra columns or unsafe quantities',()=>{
  const c=context();
  assert.equal(c.parseSystemField(f('positions','600000,"名称,测试",银行,,100,10,9,0,','positions'))[0].name,'名称,测试');
  assert.throws(()=>c.parseSystemField(f('positions','600000,x,b,,1e2,10,9,0,','positions')));
  assert.throws(()=>c.parseSystemField(f('positions','600000,x,b,,100,10,9,0,,extra','positions')));
  assert.throws(()=>c.parseSystemField(f('proposedBuy','600000,x,b,,100,10,9,0,\n000001,y,b,,100,10,9,0,','position')));
});
test('lab imports explicit availability and never assumes a halted day is tradable',()=>{
  const c=context();
  const b=c.parseSystemField(f('bars','2026-01-05,10,11,9,10,0,0,0,0','bars'))[0];
  assert.equal(b.tradable,false);assert.equal(b.buyAllowed,false);assert.equal(b.sellAllowed,false);
  assert.throws(()=>c.parseSystemField(f('bars','2026-01-05,10,11,9,10,0,,0,0','bars')));
});
test('followup data is end-of-day prices only and does not accept omitted prices as zero',()=>{
  const c=context();
  const p=c.parseSystemField(f('points','2026-01-05,10,4000','followup'))[0];
  assert.equal(p.stockClose,'10');assert.equal(p.benchmarkClose,'4000');
  assert.throws(()=>c.parseSystemField(f('points','2026-01-05,,4000','followup')));
});
test('new structured form payloads and restored idempotency fingerprints use the same codec',()=>{
  const c=context(); const field=f('fillIds','1,2','ids');
  const form={elements:[{name:'clientId',value:'first-id',type:'hidden',dataset:{}},field],dataset:{idempotent:'true'}};
  const first=c.journalPayload(form);assert.deepEqual(Array.from(first.fillIds),[1,2]);
  const saved={fields:c.journalFields(form),lastPayload:form.dataset.lastPayload};
  assert.equal(c.draftMatchesSubmitted(saved),true);
  field.value='1,3';assert.equal(c.journalPayload(form).clientId,'changed-id');
});
test('per-plan forms sharing an endpoint have separate draft identities',()=>{
  const c=context();
  assert.notEqual(c.draftKey({dataset:{draftMode:'PAPER',endpoint:'/api/v1/system/orders',draftKey:'plan-1'}}),
    c.draftKey({dataset:{draftMode:'PAPER',endpoint:'/api/v1/system/orders',draftKey:'plan-2'}}));
});
test('teaching dataset is explicitly synthetic and does not pre-confirm price/session checks',()=>{
  const c=context();const x=c.systemExample();
  assert.equal(x.instrument,'SYNTHETIC');assert.match(x.source,/合成/);
  assert.equal(x.rawPricesConfirmed,false);assert.equal(x.sessionsConfirmed,false);
  assert.ok(c.parseSystemField(f('bars',x.bars,'bars')).length>60);
});
