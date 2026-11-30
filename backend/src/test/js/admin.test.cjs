const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');

test('classification conflicts keep the actual error and draft without a misleading stale-ledger reload', async () => {
  const form=draftForm('/api/v1/system/orders',[field('clientId','retry-id'),field('ledgerVersion','3'),field('reason','同一委托')]);
  const {context,feedback,reloads}=browserScript({forms:[form],fetch:async()=>({ok:false,status:409,json:async()=>({error:'同一委托的成交方向须一致并符合交易分类'})})});
  const button={disabled:false};
  await context.submitAction(button,form.dataset.endpoint,'POST',{clientId:'retry-id'},undefined,form);
  assert.equal(reloads(),0);
  assert.match(feedback.textContent,/方向须一致/);
  assert.equal(button.disabled,false);
});

function script() {
  const context = vm.createContext({
    document: { addEventListener() {} },
    crypto: { randomUUID: () => 'replacement-request-id' },
    Date, JSON, Number, Error,
  });
  vm.runInContext(fs.readFileSync(path.join(__dirname, '../../main/resources/admin.js'), 'utf8'), context);
  return context;
}

function browserScript({storage = new Map(), token = 'session-a', forms = [], fetch} = {}) {
  const feedback = {hidden: true, textContent: '', scrollIntoView() {}};
  let reloads = 0;
  const context = vm.createContext({
    document: {
      addEventListener() {},
      getElementById(id) { return id === 'feedback' ? feedback : id === 'journal-root' ? {dataset: {mode: 'PAPER'}} : null; },
      querySelector(selector) {
        return selector === 'meta[name="csrf-token"]' ? {content: token} :
          selector.includes('logout') ? {} : null;
      },
      querySelectorAll(selector) { return selector.includes('form') ? forms : []; },
    },
    sessionStorage: {
      get length() { return storage.size; }, key(i) { return [...storage.keys()][i]; },
      getItem(k) { return storage.get(k) ?? null; }, setItem(k, v) { storage.set(k, v); }, removeItem(k) { storage.delete(k); },
    },
    window: {location: {reload() {reloads++;}, assign() {}}, addEventListener() {}},
    crypto: {randomUUID: () => 'new-request-id'},
    fetch: fetch || (async () => ({ok: true, status: 200})), Date, JSON, Number, Error,
  });
  vm.runInContext(fs.readFileSync(path.join(__dirname, '../../main/resources/admin.js'), 'utf8'), context);
  return {context, feedback, reloads: () => reloads};
}

function draftForm(endpoint, elements, mode = 'PAPER') {
  return {dataset: {endpoint, draftMode: mode, idempotent: 'true'}, elements,
    querySelector() {return null;}, querySelectorAll() {return [];}, closest() {return null;}};
}
function field(name, value, extra = {}) {
  return {name, value, type: 'text', dataset: {}, ...extra};
}

test('unknown fees stay unknown while explicitly confirmed zero stays a decimal string', () => {
  const context = script();
  const unknown = context.formPayload({elements: [field('fees', '', {dataset: {nullable: 'true'}})]});
  assert.equal(unknown.fees, null);
  const zero = context.formPayload({elements: [field('fees', '0', {dataset: {nullable: 'true'}})]});
  assert.equal(zero.fees, '0');
});

test('money strings preserve precision independently of integer share quantities', () => {
  const context = script();
  const payload = context.formPayload({elements: [field('price', '12.345600'), field('quantity', '100', {type: 'number'})]});
  assert.equal(payload.price, '12.345600');
  assert.equal(payload.quantity, 100);
});

test('review includes the numeric ledger revision that the user actually inspected', () => {
  const context = script();
  const payload = context.formPayload({elements: [field('ledgerVersion', '7', {type: 'hidden'})]});
  assert.equal(payload.ledgerVersion, 7);
});

test('execution datetime is interpreted in Beijing regardless of browser timezone', () => {
  const context = script();
  const payload = context.formPayload({elements: [field('executedAt', '2026-11-28T09:31:05', {type: 'datetime-local'})]});
  assert.equal(new Date(payload.executedAt).toISOString(), '2026-11-28T01:31:05.000Z');
});

test('malformed execution datetime is rejected before an HTTP request', () => {
  const context = script();
  assert.throws(() => context.formPayload({elements: [field('executedAt', 'not-a-date', {type: 'datetime-local'})]}));
});

test('retries preserve request identity and changed content gets a new identity', () => {
  const context = script();
  const id = field('clientId', 'original-request-id', {type: 'hidden'});
  const price = field('price', '10.00');
  const form = {elements: [id, price], dataset: {idempotent: 'true'}};
  assert.equal(context.journalPayload(form).clientId, 'original-request-id');
  assert.equal(context.journalPayload(form).clientId, 'original-request-id');
  price.value = '11.00';
  assert.equal(context.journalPayload(form).clientId, 'replacement-request-id');
  assert.equal(context.journalPayload(form).clientId, 'replacement-request-id');
});

test('pending payload and request identity survive a fresh page context', () => {
  const storage = new Map();
  const form = draftForm('/api/v1/journal/plans/3/fills', [field('clientId', 'pending-id'), field('price', '10')]);
  const first = browserScript({storage});
  first.context.journalPayload(form);
  first.context.saveJournalDraft(form);
  const second = browserScript({storage});
  const restored = draftForm(form.dataset.endpoint, [field('clientId', 'rendered-new-id'), field('price', '')]);
  assert.equal(second.context.restoreJournalFields(restored), true);
  assert.equal(second.context.journalPayload(restored).clientId, 'pending-id');
  restored.elements[1].value = '11';
  assert.equal(second.context.journalPayload(restored).clientId, 'new-request-id');
});

test('editing after an unconfirmed save separates the new draft from the recorded request', () => {
  const storage = new Map();
  const {context} = browserScript({storage});
  const form = draftForm('/api/v1/journal/plans/3/fills', [field('clientId', 'recorded-id'), field('price', '10')]);
  context.journalPayload(form);
  context.saveJournalDraft(form);
  form.elements[1].value = '11';
  context.saveJournalDraft(form);
  context.reconcileJournalDrafts(new Set(['recorded-id']));
  const recovered = draftForm(form.dataset.endpoint, [field('clientId', 'server-rendered-id'), field('price', '')]);
  browserScript({storage}).context.restoreJournalFields(recovered);
  assert.notEqual(recovered.elements[0].value, 'recorded-id');
  assert.equal(recovered.elements[1].value, '11');
});

test('editing and reverting an unconfirmed payload still retries the original request', () => {
  const {context} = browserScript();
  const form = draftForm('/api/v1/journal/plans/3/fills', [field('clientId', 'pending-id'), field('price', '10')]);
  context.journalPayload(form);
  context.saveJournalDraft(form);
  form.elements[1].value = '11';
  context.saveJournalDraft(form);
  form.elements[1].value = '10';
  context.saveJournalDraft(form);
  assert.equal(context.journalPayload(form).clientId, 'pending-id');
  context.saveJournalDraft(form);
  context.reconcileJournalDrafts(new Set(['pending-id']));
  assert.equal(context.restoreJournalFields(form), false, 'confirmed unchanged request is cleared');
});

test('confirmed drafts compare the actual JSON payload rather than raw input spelling', () => {
  const {context} = browserScript();
  const form = draftForm('/api/v1/journal/plans/3/fills', [field('clientId', 'recorded-id'), field('quantity', '010', {type:'number'})]);
  context.journalPayload(form);
  context.saveJournalDraft(form);
  form.elements[1].value = '10';
  context.saveJournalDraft(form);
  context.reconcileJournalDrafts(new Set(['recorded-id']));
  assert.equal(context.restoreJournalFields(form), false, 'same serialized quantity is already confirmed, not a second fill');
});

test('review draft keeps the inspected revision until explicit acknowledgement', () => {
  const storage = new Map();
  const first = browserScript({storage});
  const form = draftForm('/api/v1/journal/plans/3/review', [field('ledgerVersion', '2'), field('lesson', 'keep my lesson')]);
  first.context.saveJournalDraft(form);
  const next = browserScript({storage});
  const restored = draftForm(form.dataset.endpoint, [field('ledgerVersion', '4'), field('lesson', '')]);
  next.context.restoreJournalFields(restored);
  assert.equal(restored.elements[0].value, '2');
  assert.equal(restored.elements[1].value, 'keep my lesson');
  assert.equal(next.context.reviewNeedsAcknowledgement(restored), true);
  next.context.adoptReviewRevision(restored);
  assert.equal(restored.elements[0].value, '4');
  assert.equal(next.context.reviewNeedsAcknowledgement(restored), false);
});

test('temporarily absent review forms retain their draft across other writes', () => {
  const storage = new Map();
  const context = browserScript({storage}).context;
  const review = draftForm('/api/v1/journal/plans/3/review', [field('ledgerVersion', '2'), field('lesson', 'restore after closing again')]);
  context.saveJournalDraft(review);
  const reopened = browserScript({storage, forms: []}).context;
  reopened.persistJournalDrafts();
  const restored = draftForm(review.dataset.endpoint, [field('ledgerVersion', '6'), field('lesson', '')]);
  assert.equal(browserScript({storage}).context.restoreJournalFields(restored), true);
  assert.equal(restored.elements[1].value, 'restore after closing again');
});

test('drafts are isolated between modes and authentication sessions', () => {
  const storage = new Map();
  const first = browserScript({storage}).context;
  first.saveJournalDraft(draftForm('/api/v1/journal/plans', [field('rationale', 'private draft')]));
  const live = draftForm('/api/v1/journal/plans', [field('rationale', '')], 'LIVE');
  assert.equal(first.restoreJournalFields(live), false);
  const other = browserScript({storage, token: 'session-b'}).context;
  const form = draftForm('/api/v1/journal/plans', [field('rationale', '')]);
  assert.equal(other.restoreJournalFields(form), false);
});

test('a page permits only one outstanding write and preserves other edited forms', async () => {
  const resolves = [];
  let requests = 0;
  const storage = new Map();
  const other = draftForm('/api/v1/journal/plans/4/review', [field('lesson', 'unsubmitted draft')]);
  other.dataset.dirty = 'true';
  const browser = browserScript({storage, forms: [other], fetch: () => {
    requests++;
    if (requests > 1) return Promise.resolve({ok: true, status: 200});
    return new Promise(resolve => {resolves.push(resolve);});
  }});
  const first = browser.context.submitAction({disabled: false}, '/api/v1/journal/plans/3/cancel', 'POST');
  const second = browser.context.submitAction({disabled: false}, '/api/v1/journal/plans/4/cancel', 'POST');
  const count = requests;
  for (const resolve of resolves) resolve({ok: true, status: 200});
  await Promise.all([first, second]);
  assert.equal(count, 1);
  assert.equal(browser.reloads(), 1);
  await browser.context.submitAction({disabled: false}, '/api/v1/journal/plans/5/cancel', 'POST');
  assert.equal(requests, 1, 'keep the write lock while the browser is switching documents');
  const recovered = draftForm(other.dataset.endpoint, [field('lesson', '')]);
  browserScript({storage}).context.restoreJournalFields(recovered);
  assert.equal(recovered.elements[0].value, 'unsubmitted draft');
});
