const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { test: check } = require('node:test');

// Read the Kotlin sources on every run. The optional root selects an isolated
// production-source snapshot for validation before the change is integrated.
const sourceRoot = path.resolve(process.env.NPUCOURSE_TEST_SOURCE_ROOT || path.join(__dirname, '../..'));
const readSource = relative => fs.readFileSync(path.join(sourceRoot, relative), 'utf8');
const kotlinDollar = "${'$'}";
function raw(source, name) {
  const match = source.match(new RegExp(String.raw`(?:const val|val) ${name}\s*=\s*"""([\s\S]*?)"""`));
  assert.ok(match, `Kotlin script ${name} must exist`);
  return match[1].split(kotlinDollar).join('$');
}
const extractor = readSource('app/src/main/java/com/example/npucourse/domain/importer/WduTimetableExtractor.kt');
const bridge = readSource('app/src/main/java/com/example/npucourse/domain/importer/WduAcademicBridge.kt');
const native = readSource('app/src/main/java/com/example/npucourse/ui/screens/importer/WduNativeLoginPanel.kt');
const normalizer = raw(extractor, 'NORMALIZE');
const scripts = {
  'normalize.js': normalizer,
  'read.js': raw(extractor, 'READ_SCRIPT').replace('__NORMALIZE__', normalizer).replace('__ORIGIN__', '"https://zfjw.wdu.edu.cn"').replace('__READ_ID__', '"synthetic-read"')
};
for (const name of ['CARD_SCRIPT', 'STATUS_SCRIPT', 'CLOSE_SCRIPT', 'TIMETABLE_SCRIPT']) {
  scripts[name.toLowerCase() + '.js'] = raw(bridge, name);
}
const guard = raw(native, 'GUARD');
for (const [name, blocked, prefix] of [
  ['PROBE', 'JSON.stringify({ready:false})', '(function(){'],
  ['SUBMIT', "'blocked'", '(function(data){'],
  ['REFRESH_CAPTCHA', "'blocked'", '(function(){']
]) {
  const match = native.match(new RegExp(String.raw`val ${name} = [^\n]*\+ """([\s\S]*?)"""`));
  assert.ok(match, `Kotlin native script ${name} must exist`);
  const body = match[1].split(kotlinDollar).join('$');
  scripts['native_' + name.toLowerCase() + '.js'] = (prefix + guard.replace('__BLOCKED__', blocked) + body)
    .replace('__ARGUMENTS__', JSON.stringify({ username: '__PASSWORD__', password: 'synthetic password', captcha: 'abcd' }));
}

for (const [name, source] of Object.entries(scripts)) check(`JavaScript syntax ${name}`, () => new vm.Script(source));

const normalizeContext = vm.createContext({});
// These four overrides are present in the school's public jquery.extends.contact-min.js.
vm.runInContext(`Array.prototype.filter=function(f,g){var a=[];for(var i=0;i<this.length;i++)if(f.call(g,i,this[i],this))a.push(this[i]);return a;};
  Array.prototype.some=function(f,g){for(var i=0;i<this.length;i++)if(f.call(g,i,this[i],this))return true;return false;};
  Array.prototype.every=function(){return true;};String.prototype.trim=function(){return String(this).replace(/\\s+/ig,'');};`, normalizeContext);
const normalize = vm.runInContext(scripts['normalize.js'], normalizeContext);
const params = { xnm: '2026', xqm: '3', termLabel: '2026-2027学年 第一学期' };
const row = { kcmc: '合成课程', xm: '合成教师', cdmc: '合成教室', xqj: '1', jcs: '1-2', jc: '1-2节',
  zcd: '1-5周,7-13周', zcmc: '讲师', xnm: '2026', xqm: '3' };
const response = overrides => ({ xsxx: { XM: 'PRIVATE_STUDENT', XH: 'PRIVATE_NUMBER' }, xkkg: true,
  jfckbkg: true, xnxqsfkz: 'false', kbList: [{ ...row }], sjkList: [], jxhjkcList: [], ...overrides });
check('32 observed-contract meetings survive the school filter override without leaking student identity', () => {
  const data = response({ kbList: Array.from({ length: 32 }, (_, i) => ({ ...row, kcmc: `合成课程${i + 1}` })) });
  const result = normalize(data, params);
  assert.equal(result.ok, true); assert.equal(result.rowCount, 32); assert.equal(result.scheduledCount, 32);
  assert.equal(result.unscheduledCount, 0); assert.match(result.csv, /星期一 第1-2节/);
  assert.match(result.csv, /1,2,3,4,5,7,8,9,10,11,12,13/);
  assert.doesNotMatch(result.csv, /PRIVATE_STUDENT|PRIVATE_NUMBER|讲师/);
});
check('odd-week data is expanded from zcd', () => {
  const result = normalize(response({ kbList: [{ ...row, zcd: '1-17周(单)' }] }), params);
  assert.equal(result.ok, true); assert.match(result.csv, /1,3,5,7,9,11,13,15,17/);
});
check('CSV quotes and line breaks in a course title are retained', () => {
  const result = normalize(response({ kbList: [{ ...row, kcmc: 'A"B\nC' }] }), params);
  assert.equal(result.ok, true); assert.match(result.csv, /"A""B\nC"/);
});
check('school trim override cannot remove interior spaces in course or teacher names', () => {
  const result = normalize(response({ kbList: [{ ...row, kcmc: '  Synthetic Course  ', xm: 'Teacher Name' }] }), params);
  assert.equal(result.ok, true); assert.match(result.csv, /"Synthetic Course"/); assert.match(result.csv, /"Teacher Name"/);
});
for (const [name, override] of [
  ['missing registration', { xsxx: null }], ['closed timetable', { xkkg: false }],
  ['payment restriction', { jfckbkg: false }], ['restricted selected semester', { xnxqsfkz: 'true' }]
]) check(name, () => assert.equal(normalize(response(override), params).code, 'WDU_BLOCKED'));
check('semester mismatch cannot import another term', () => assert.equal(
  normalize(response({ kbList: [{ ...row, xqm: '12' }] }), params).code, 'WDU_CHANGED'));
for (const [name, override] of [
  ['unknown week text', { zcd: '待定，联系教师' }], ['missing week schedule', { zcd: '' }],
  ['invalid weekday', { xqj: '8' }], ['reversed sections', { jcs: '3-1' }], ['missing course title', { kcmc: '' }]
]) check(name, () => assert.equal(normalize(response({ kbList: [{ ...row, ...override }] }), params).ok, false));
check('formatted-only practice records stop the whole read with visible counts', () => {
  const result = normalize(response({ sjkList: [{ sjkcgs: '未知实践课程结构' }], jxhjkcList: [{ jxhjkcgs: '未知教学环节' }] }), params);
  assert.equal(result.code, 'WDU_UNSCHEDULED'); assert.equal(result.practicalCount, 1); assert.equal(result.segmentCount, 1);
  assert.equal(result.csv, undefined);
});
check('named practical and teaching records are retained as pending preview records', () => {
  const result = normalize(response({ sjkList: [{ kcmc: '合成实践', sjkcgs: '实践原文' }],
    jxhjkcList: [{ kcmc: '合成教学环节', jxhjkcgs: '环节原文' }] }), params);
  assert.equal(result.ok, true); assert.equal(result.rowCount, 3); assert.equal(result.unscheduledCount, 2);
  assert.match(result.csv, /合成实践/); assert.match(result.csv, /合成教学环节/);
});
check('empty response cannot clear the local timetable', () => assert.equal(normalize(response({ kbList: [] }), params).code, 'WDU_EMPTY'));
check('oversized response fails before iteration', () => assert.equal(normalize(response({ kbList: Array(5001).fill(row) }), params).code, 'WDU_TOO_LARGE'));
check('current page filters remain visible in the preview receipt', () => assert.equal(
  normalize(response(), { ...params, kclbdm: 'synthetic-category' }).hasFilters, true));

function visibleNode(extra = {}) {
  return { getClientRects: () => [{}], disabled: false, innerText: '', closest: () => null, ...extra };
}
function browserContext(url) {
  const parsed = new URL(url), timers = [];
  const location = { ...Object.fromEntries(['href', 'origin', 'protocol', 'hostname', 'port', 'pathname', 'username', 'password'].map(k => [k, parsed[k]])),
    assigned: null, assign(value) { this.assigned = value; } };
  const context = vm.createContext({ URL, location, setTimeout: fn => { timers.push(fn); return timers.length; },
    getComputedStyle: () => ({ display: 'block', visibility: 'visible' }) });
  context.window = context; context.timers = timers;
  return context;
}
function portalContext(target, cardCount = 1) {
  const context = browserContext('https://portal.wdu.edu.cn/main.html#/Tourist');
  let clickCount = 0, emit;
  const card = visibleNode({ innerText: '教务系统', click() { clickCount++; emit = () => context.open(target); } });
  context.document = { querySelectorAll(selector) { return selector.includes('.serviceName') ? Array(cardCount).fill(card).map(x => ({ ...x })) : []; } };
  const original = () => { throw new Error('An unvalidated popup escaped'); };
  context.open = original;
  return { context, original, clicks: () => clickCount, emit: () => emit() };
}
check('asynchronous portal card hands off HTTPS without returning its ticket to native code', () => {
  const state = portalContext('https://academic.vendor.test/login?ticket=SYNTHETIC_SECRET');
  assert.equal(JSON.parse(vm.runInContext(scripts['card_script.js'], state.context)).code, 'waiting');
  assert.equal(state.clicks(), 1); state.emit();
  const status = JSON.parse(state.context.__npucourseWduPortalHandoff.status());
  assert.equal(status.origin, 'https://academic.vendor.test'); assert.doesNotMatch(JSON.stringify(status), /SYNTHETIC_SECRET/);
  assert.equal(state.context.__npucourseWduPortalHandoff.continueTo(status.origin), 'navigating');
  assert.equal(state.context.location.assigned, 'https://academic.vendor.test/login?ticket=SYNTHETIC_SECRET');
  assert.equal(state.context.open, state.original);
});
check('only the observed exact WDU ticket route upgrades HTTP before any request', () => {
  const state = portalContext('http://zfjw.wdu.edu.cn/jwglxt/ticketlogin?ticket=synthetic');
  vm.runInContext(scripts['card_script.js'], state.context); state.emit();
  const status = JSON.parse(state.context.__npucourseWduPortalHandoff.status());
  assert.equal(status.origin, 'https://zfjw.wdu.edu.cn');
  state.context.__npucourseWduPortalHandoff.continueTo(status.origin);
  assert.equal(state.context.location.assigned, 'https://zfjw.wdu.edu.cn/jwglxt/ticketlogin?ticket=synthetic');
});
check('the actual portal SSO entry upgrades to HTTPS before entering its redirect chain', () => {
  const state = portalContext('http://zfjw.wdu.edu.cn/sso/ddlogin');
  vm.runInContext(scripts['card_script.js'], state.context); state.emit();
  const status = JSON.parse(state.context.__npucourseWduPortalHandoff.status());
  assert.equal(status.origin, 'https://zfjw.wdu.edu.cn');
  state.context.__npucourseWduPortalHandoff.continueTo(status.origin);
  assert.equal(state.context.location.assigned, 'https://zfjw.wdu.edu.cn/sso/ddlogin');
});
for (const target of ['http://other.vendor.test/ticketlogin', 'http://zfjw.wdu.edu.cn/other',
  'https://user:secret@zfjw.wdu.edu.cn/jwglxt/ticketlogin', 'https://zfjw.wdu.edu.cn:8443/jwglxt/ticketlogin']) {
  check(`unsafe card target rejected ${new URL(target).origin}`, () => {
    const state = portalContext(target); vm.runInContext(scripts['card_script.js'], state.context); state.emit();
    const result = JSON.parse(state.context.__npucourseWduPortalHandoff.status());
    assert.ok(['untrusted', 'insecure-target'].includes(result.code)); assert.equal(state.context.location.assigned, null);
  });
}
check('ambiguous visible portal cards are never clicked', () => {
  const state = portalContext('https://zfjw.wdu.edu.cn/', 2);
  assert.equal(JSON.parse(vm.runInContext(scripts['card_script.js'], state.context)).code, 'ambiguous');
  assert.equal(state.clicks(), 0);
});
check('a lookalike portal cannot execute the bridge', () => {
  const state = browserContext('https://portal.wdu.edu.cn.evil.test/main.html');
  assert.equal(JSON.parse(vm.runInContext(scripts['card_script.js'], state)).code, 'wrong-page');
});

function readContext({ defer = false, raw = response(), status = 200, changed = false } = {}) {
  const context = browserContext('https://zfjw.wdu.edu.cn/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html');
  const year = { value: '2026', selectedIndex: 0, options: [{ text: '2026-2027学年' }] };
  const term = { value: '3', selectedIndex: 0, options: [{ text: '第一学期' }] };
  context.document = { querySelectorAll: () => [], getElementById: id => id === 'xnm' ? year : id === 'xqm' ? term : null };
  context.paramMap = () => ({ ...params, kzlx: 'ck', xsdm: '', kclbdm: '', kclxdm: '', unapproved: 'do-not-send' });
  let xhr;
  context.XMLHttpRequest = class {
    constructor() { xhr = this; this.readyState = 0; this.responseText = JSON.stringify(raw); this.status = status; this.headers = {}; }
    open(method, url, async) { this.method = method; this.url = url; this.async = async; this.readyState = 1; }
    setRequestHeader(name, value) { this.headers[name] = value; }
    send(body) { this.body = body; if (!defer) this.finish(); }
    finish() { this.readyState = 4; if (changed) term.value = '12'; this.onload(); }
    abort() { this.aborted = true; }
  };
  return { context, xhr: () => xhr };
}
check('same-origin request uses official paramMap and sends only observed read fields', () => {
  const state = readContext(); vm.runInContext(scripts['read.js'], state.context);
  const xhr = state.xhr(), result = state.context.__npucourseWduTimetableRead.result;
  assert.equal(xhr.method, 'POST'); assert.equal(xhr.url, 'https://zfjw.wdu.edu.cn/jwglxt/kbcx/xskbcx_cxXsgrkb.html');
  assert.equal(xhr.withCredentials, true); assert.equal(result.ok, true); assert.equal(result.rowCount, 1);
  assert.doesNotMatch(xhr.body, /unapproved|termLabel/); assert.match(xhr.body, /kzlx=ck/);
});
check('changing selected semester before response invalidates the read', () => {
  const state = readContext({ changed: true }); vm.runInContext(scripts['read.js'], state.context);
  assert.equal(state.context.__npucourseWduTimetableRead.result.code, 'WDU_CHANGED');
});
check('HTTP error cannot become a successful empty timetable', () => {
  const state = readContext({ status: 401 }); vm.runInContext(scripts['read.js'], state.context);
  assert.equal(state.context.__npucourseWduTimetableRead.result.code, 'WDU_NETWORK');
});
check('read cleanup aborts only its own in-flight request', () => {
  const state = readContext({ defer: true }); vm.runInContext(scripts['read.js'], state.context);
  state.context.__npucourseWduTimetableRead.cancel(); assert.equal(state.xhr().aborted, true);
});

check('native login refuses a foreign CAS origin before inspecting inputs', () => {
  const context = browserContext('https://cas.wdu.edu.cn.evil.test/cas/login');
  assert.equal(JSON.parse(vm.runInContext(scripts['native_probe.js'], context)).ready, false);
  assert.equal(vm.runInContext(scripts['native_submit.js'], context), 'blocked');
});

check('native login drives visible official inputs and its original button while preserving hidden CAS fields', () => {
  const context = browserContext('https://cas.wdu.edu.cn/cas/login?service=https%3A%2F%2Fportal.wdu.edu.cn%2Fmain.html');
  class Input {
    set value(value) { this.content = value; }
    get value() { return this.content; }
    dispatchEvent(event) { this.events.push(event.type); }
    getClientRects() { return [{}]; }
  }
  context.HTMLInputElement = Input;
  context.Event = class { constructor(type) { this.type = type; } };
  const username = Object.assign(new Input(), { events: [] });
  const password = Object.assign(new Input(), { events: [] });
  const fields = { execution: 'UNCHANGED_EXECUTION', _eventId: 'submit', currentMenu: '1' };
  const form = { action: 'login', querySelector(selector) { const key = /name="([^"]+)"/.exec(selector)[1]; return fields[key]; } };
  const visibleForm = { querySelectorAll: () => [username] };
  password.closest = () => visibleForm;
  let clicks = 0;
  const button = visibleNode({ isConnected: true, click: () => clicks++ });
  context.document = {
    getElementById: id => id === 'fm1' ? form : null,
    querySelectorAll(selector) {
      if (selector === 'input[type="password"]') return [password];
      if (selector.split(',').includes('button.login-btn')) return [button];
      return [];
    }
  };
  assert.equal(JSON.parse(vm.runInContext(scripts['native_probe.js'], context)).ready, true);
  assert.equal(vm.runInContext(scripts['native_submit.js'], context), 'submitted');
  assert.equal(username.value, '__PASSWORD__'); assert.equal(password.value, 'synthetic password');
  assert.deepEqual(username.events, ['input', 'change']); assert.deepEqual(password.events, ['input', 'change']);
  assert.deepEqual(fields, { execution: 'UNCHANGED_EXECUTION', _eventId: 'submit', currentMenu: '1' });
  assert.equal(clicks, 0); context.timers[0](); assert.equal(clicks, 1);
});

check('personal timetable follows the official menu and captures its later same-origin popup', () => {
  const context = browserContext('https://zfjw.wdu.edu.cn/jwglxt/xtgl/index_initMenu.html');
  const onclick = "clickMenu('N2151','/kbcx/xskbcx_cxXskbcxIndex.html','个人课表查询','null')";
  let emit, clicks = 0;
  const menu = visibleNode({ innerText: '个人课表查询', getAttribute: () => onclick,
    click() { clicks++; emit = () => context.open('/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151'); } });
  context.document = { querySelectorAll: () => [menu] };
  context.open = () => { throw new Error('Uncaptured timetable popup'); };
  assert.equal(vm.runInContext(scripts['timetable_script.js'], context), 'waiting');
  assert.equal(clicks, 1); emit(); assert.equal(context.__npucourseWduTimetable.code, 'clicked');
  assert.equal(context.location.assigned, 'https://zfjw.wdu.edu.cn/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151');
});

function loginControl(text, { tagName = 'BUTTON', hidden = false, ...extra } = {}) {
  return visibleNode({ tagName, innerText: text, clicks: 0,
    getClientRects: () => hidden ? [] : [{}], click() { this.clicks++; }, ...extra });
}
function runPortalLogin(controls, url = 'https://portal.wdu.edu.cn/main.html#/Tourist') {
  const context = browserContext(url);
  context.getComputedStyle = node => ({ display: node.display || 'block', visibility: node.visibility || 'visible' });
  context.document = { querySelectorAll(selector) {
    const tags = selector.split(',').map(tag => tag.toUpperCase());
    return controls.filter(node => tags.includes(node.tagName));
  } };
  return JSON.parse(vm.runInContext(scripts['card_script.js'], context));
}

check('current portal clicks its unique visible 立即登录 button and leaves the header 登录 span alone', () => {
  const button = loginControl('立即登录');
  const header = loginControl('登录', { tagName: 'SPAN' });
  assert.equal(runPortalLogin([header, button]).code, 'login-clicked');
  assert.equal(button.clicks, 1); assert.equal(header.clicks, 0);
});
check('existing exact login button labels still use the original handler', () => {
  for (const label of ['登录', '登錄', 'LOGIN']) {
    const button = loginControl(label);
    assert.equal(runPortalLogin([button]).code, 'login-clicked'); assert.equal(button.clicks, 1);
  }
});
check('a hidden login control does not make the visible 立即登录 button ambiguous', () => {
  const hidden = loginControl('登录', { hidden: true });
  const visible = loginControl('立即登录');
  assert.equal(runPortalLogin([hidden, visible]).code, 'login-clicked');
  assert.equal(visible.clicks, 1); assert.equal(hidden.clicks, 0);
});
check('two visible 立即登录 controls remain ambiguous and neither is clicked', () => {
  const first = loginControl('立即登录'), second = loginControl('立即登录');
  assert.equal(runPortalLogin([first, second]).code, 'ambiguous');
  assert.equal(first.clicks + second.clicks, 0);
});
check('disabled or CSS-hidden 立即登录 controls are never clicked', () => {
  for (const extra of [{ disabled: true }, { display: 'none' }, { visibility: 'hidden' }]) {
    const button = loginControl('立即登录', extra);
    assert.equal(runPortalLogin([button]).code, 'missing'); assert.equal(button.clicks, 0);
  }
});
check('login label matching remains exact and never clicks informational text', () => {
  for (const label of ['立即登录帮助', '请立即登录', 'LOGIN HELP']) {
    const button = loginControl(label);
    assert.equal(runPortalLogin([button]).code, 'missing'); assert.equal(button.clicks, 0);
  }
  const header = loginControl('登录', { tagName: 'SPAN' });
  assert.equal(runPortalLogin([header]).code, 'missing'); assert.equal(header.clicks, 0);
});
check('立即登录 preserves the exact official HTTPS portal guard', () => {
  for (const url of ['http://portal.wdu.edu.cn/main.html', 'https://portal.wdu.edu.cn.evil.test/main.html',
    'https://user:secret@portal.wdu.edu.cn/main.html', 'https://portal.wdu.edu.cn:8443/main.html',
    'https://portal.wdu.edu.cn/other']) {
    const button = loginControl('立即登录');
    assert.equal(runPortalLogin([button], url).code, 'wrong-page'); assert.equal(button.clicks, 0);
  }
});

function mobileCasContext({ count = 1, disabled = false, hidden = false, label = 'LOGIN', method = 'post',
  action = 'https://cas.wdu.edu.cn/cas/login?service=synthetic', ownerId = 'fm1Input', passwordOnSms = false,
  buttonOnSms = false, modernAlso = false } = {}) {
  const context = browserContext('https://cas.wdu.edu.cn/cas/login?service=synthetic');
  class Input {
    set value(value) { this.content = value; }
    get value() { return this.content; }
    dispatchEvent(event) { this.events.push(event.type); }
    getClientRects() { return this.hidden ? [] : [{}]; }
    closest() { return this.form; }
  }
  context.HTMLInputElement = Input;
  context.Event = class { constructor(type) { this.type = type; } };
  const hiddenValues = { execution: 'UNCHANGED_EXECUTION', _eventId: 'submit', currentMenu: '1',
    mfaState: 'UNCHANGED_MFA_STATE', failN: 'UNCHANGED_FAIL_COUNT', username: 'HIDDEN_USERNAME', password: 'HIDDEN_PASSWORD' };
  const hiddenForm = { action: 'login', querySelector(selector) {
    const key = /name="([^"]+)"/.exec(selector)[1]; return { value: hiddenValues[key] };
  }, submit() { assert.fail('The native script must click the original visible control'); } };
  const smsForm = { id: 'fm2Input', method: 'post', action: 'login' };
  const visibleForm = { id: ownerId, method, action, querySelectorAll: () => [username],
    submit() { assert.fail('The original visible button owns submission'); } };
  const username = Object.assign(new Input(), { tagName: 'INPUT', type: 'text', id: 'username', name: 'username',
    value: '', form: visibleForm, events: [] });
  const password = Object.assign(new Input(), { tagName: 'INPUT', type: 'password', id: 'password', name: 'password',
    value: '', form: passwordOnSms ? smsForm : visibleForm, events: [] });
  const buttons = Array.from({ length: count }, () => Object.assign(new Input(), {
    tagName: 'INPUT', type: 'button', name: 'button', value: label, disabled, hidden, isConnected: true,
    form: buttonOnSms ? smsForm : visibleForm, events: [], clicks: 0,
    click() { this.clicks++; }
  }));
  const modern = modernAlso ? visibleNode({ tagName: 'BUTTON', isConnected: true, clicks: 0,
    click() { this.clicks++; } }) : null;
  context.document = {
    getElementById: id => ({ fm1: hiddenForm, fm1Input: visibleForm, fm2Input: smsForm }[id] || null),
    querySelectorAll(selector) {
      if (selector === 'input[type="password"]') return [password];
      const parts = selector.split(',');
      const selected = [];
      if (modern && parts.includes('button.login-btn')) selected.push(modern);
      if (parts.includes('form#fm1Input input[type="button"][name="button"]')) selected.push(...buttons);
      return selected;
    }
  };
  return { context, username, password, buttons, modern, hiddenValues };
}
function probeMobile(state) { return JSON.parse(vm.runInContext(scripts['native_probe.js'], state.context)); }
function submitMobile(state) { return vm.runInContext(scripts['native_submit.js'], state.context); }

check('observed mobile CAS fm1Input and LOGIN input button become ready without a modern login-btn', () => {
  const state = mobileCasContext();
  assert.equal(probeMobile(state).ready, true);
  assert.equal(state.buttons[0].clicks, 0);
});
check('mobile CAS updates only visible account fields and clicks its original Vue control once', () => {
  const state = mobileCasContext(), hiddenBefore = { ...state.hiddenValues };
  assert.equal(submitMobile(state), 'submitted');
  assert.equal(state.username.value, '__PASSWORD__'); assert.equal(state.password.value, 'synthetic password');
  assert.deepEqual(state.username.events, ['input', 'change']); assert.deepEqual(state.password.events, ['input', 'change']);
  assert.deepEqual(state.hiddenValues, hiddenBefore);
  assert.equal(state.buttons[0].clicks, 0); assert.equal(state.context.timers.length, 1);
  state.context.timers[0](); assert.equal(state.buttons[0].clicks, 1);
  assert.deepEqual(state.hiddenValues, hiddenBefore);
});
check('duplicate mobile original submit controls are unavailable and never filled or clicked', () => {
  const state = mobileCasContext({ count: 2 });
  assert.equal(probeMobile(state).ready, false); assert.equal(submitMobile(state), 'unavailable');
  assert.equal(state.username.value, ''); assert.equal(state.password.value, '');
  assert.equal(state.buttons[0].clicks + state.buttons[1].clicks, 0);
});
check('disabled or hidden mobile submit control is never ready or clicked', () => {
  for (const options of [{ disabled: true }, { hidden: true }]) {
    const state = mobileCasContext(options);
    assert.equal(probeMobile(state).ready, false); assert.equal(submitMobile(state), 'unavailable');
    assert.equal(state.username.value, ''); assert.equal(state.password.value, '');
    assert.equal(state.buttons[0].clicks, 0);
  }
});
check('a modern and mobile control visible together remain ambiguous', () => {
  const state = mobileCasContext({ modernAlso: true });
  assert.equal(probeMobile(state).ready, false); assert.equal(submitMobile(state), 'unavailable');
  assert.equal(state.username.value, ''); assert.equal(state.buttons[0].clicks + state.modern.clicks, 0);
});
check('mobile submit is bound to the password form and never to the SMS form', () => {
  for (const options of [{ ownerId: 'fm2Input' }, { buttonOnSms: true }, { passwordOnSms: true }]) {
    const state = mobileCasContext(options);
    assert.equal(probeMobile(state).ready, false); assert.equal(submitMobile(state), 'unavailable');
    assert.equal(state.username.value, ''); assert.equal(state.password.value, '');
    assert.equal(state.buttons[0].clicks, 0);
  }
});
check('mobile submit requires the observed POST action on the same HTTPS CAS login endpoint', () => {
  for (const options of [{ method: 'get' }, { action: 'https://evil.test/cas/login' },
    { action: 'http://cas.wdu.edu.cn/cas/login' }, { action: 'https://user:secret@cas.wdu.edu.cn/cas/login' },
    { action: 'https://cas.wdu.edu.cn:8443/cas/login' }, { action: 'https://cas.wdu.edu.cn/cas/other' }]) {
    const state = mobileCasContext(options);
    assert.equal(probeMobile(state).ready, false); assert.equal(submitMobile(state), 'unavailable');
    assert.equal(state.username.value, ''); assert.equal(state.password.value, '');
    assert.equal(state.buttons[0].clicks, 0);
  }
});
check('mobile input button matches observed locale login text exactly and never an informational label', () => {
  for (const label of ['LOGIN HELP', 'LOGIN NOW', 'SEND CODE', '登录帮助']) {
    const state = mobileCasContext({ label });
    assert.equal(probeMobile(state).ready, false); assert.equal(submitMobile(state), 'unavailable');
    assert.equal(state.username.value, ''); assert.equal(state.buttons[0].clicks, 0);
  }
});

check('Chinese mobile CAS 登录 input button is ready without an English or modern button', () => {
  const state = mobileCasContext({ label: '登录' });
  assert.equal(probeMobile(state).ready, true);
  assert.equal(state.buttons[0].clicks, 0);
});
check('Chinese mobile CAS submits through its original button and preserves hidden CAS values', () => {
  const state = mobileCasContext({ label: '登录' }), hiddenBefore = { ...state.hiddenValues };
  assert.equal(submitMobile(state), 'submitted');
  assert.equal(state.username.value, '__PASSWORD__'); assert.equal(state.password.value, 'synthetic password');
  assert.deepEqual(state.username.events, ['input', 'change']); assert.deepEqual(state.password.events, ['input', 'change']);
  assert.deepEqual(state.hiddenValues, hiddenBefore);
  assert.equal(state.buttons[0].clicks, 0); assert.equal(state.context.timers.length, 1);
  state.context.timers[0](); assert.equal(state.buttons[0].clicks, 1);
  assert.deepEqual(state.hiddenValues, hiddenBefore);
});
check('Chinese mobile submit remains unavailable for duplicates disabled hidden or mixed controls', () => {
  for (const options of [{ count: 2 }, { disabled: true }, { hidden: true }, { modernAlso: true }]) {
    const state = mobileCasContext({ label: '登录', ...options });
    assert.equal(probeMobile(state).ready, false); assert.equal(submitMobile(state), 'unavailable');
    assert.equal(state.username.value, ''); assert.equal(state.password.value, '');
    assert.equal(state.buttons[0].clicks, 0);
    if (state.modern) assert.equal(state.modern.clicks, 0);
  }
});
check('Chinese mobile label cannot bypass HTTPS POST or password form ownership guards', () => {
  for (const options of [{ method: 'get' }, { action: 'https://evil.test/cas/login' },
    { action: 'http://cas.wdu.edu.cn/cas/login' }, { action: 'https://user:secret@cas.wdu.edu.cn/cas/login' },
    { action: 'https://cas.wdu.edu.cn:8443/cas/login' }, { action: 'https://cas.wdu.edu.cn/cas/other' },
    { ownerId: 'fm2Input' }, { buttonOnSms: true }, { passwordOnSms: true }]) {
    const state = mobileCasContext({ label: '登录', ...options });
    assert.equal(probeMobile(state).ready, false); assert.equal(submitMobile(state), 'unavailable');
    assert.equal(state.username.value, ''); assert.equal(state.password.value, '');
    assert.equal(state.buttons[0].clicks, 0);
  }
});

