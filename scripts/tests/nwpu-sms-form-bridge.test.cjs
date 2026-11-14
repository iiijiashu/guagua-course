const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');

const kotlin = fs.readFileSync(path.join(__dirname, '../../app/src/main/java/com/example/npucourse/domain/auth/NwpuSmsFormBridge.kt'), 'utf8');
const exactFunction = kotlin.match(/private const val FUNCTION = """([\s\S]*?)"""/)[1];

function page(options = {}) {
  let now = 0, timerId = 0, sendClicks = 0, submitClicks = 0;
  const timers = new Map(), listeners = new Map(), modeChanges = [];
  function field(value = '') {
    return { value, events: [], dispatchEvent(event) { this.events.push(event.type); } };
  }
  const username = field(), code = field(), duplicateUsername = field('password-form-account');
  const hidden = { menu: field('2'), execution: field('fixture-execution'), event: field('fixture-event') };
  const send = {
    disabled: false, textContent: 'Send',
    getAttribute: () => options.badHandler ? 'sendElsewhere(this)' : 'javascript:sendToken(this);',
    click() { sendClicks++; this.disabled = true; if (options.throwOnSend) throw Error('fixture click'); }
  };
  const submit = { disabled: false, click() { submitClicks++; } };
  const selectors = {
    '[name="username"]': username, '[name="password"]': code,
    'button[onclick*="sendToken("]': send,
    'input[type="submit"],button[type="submit"]': submit,
    'input[name="currentMenu"]': hidden.menu,
    'input[name="execution"]': hidden.execution,
    'input[name="_eventId"]': hidden.event
  };
  const form = {
    method: options.method || 'post', action: options.action || 'login',
    querySelector(selector) { return options.missing === selector ? null : selectors[selector]; },
    submit() { throw Error('Must click the official submit control'); }
  };
  const model = { currentMenu: '1', changeMenu(mode) { modeChanges.push(mode); if (!options.refuseSwitch) this.currentMenu = mode; } };
  const origin = options.origin || 'https://uis.nwpu.edu.cn';
  const pathname = options.pathname || '/cas/login';
  const document = {
    getElementById(id) {
      if (id === 'fm2') return options.noForm ? null : form;
      if (id === 'vue_main') return { __vue__: model };
      if (id === 'username') return duplicateUsername;
      return null;
    }
  };
  const eventSource = {
    on(name, handler) { listeners.set(name, handler); },
    off(name, handler) { if (listeners.get(name) === handler) listeners.delete(name); }
  };
  const context = {
    document, location: { origin, pathname, href: origin + pathname + '?service=fixture' },
    URL, Event: class Event { constructor(type, init) { this.type = type; Object.assign(this, init); } },
    Date: { now: () => now },
    jQuery: options.noJquery ? null : () => eventSource,
    sendToken() {},
    setTimeout(callback, delay) { const id = ++timerId; timers.set(id, { callback, at: now + delay }); return id; },
    clearTimeout(id) { timers.delete(id); }
  };
  context.window = context;
  const fn = vm.runInNewContext(exactFunction, context);
  const run = (action = 'status', account = '', token = '') => JSON.parse(fn(action, account, token));
  function complete(body, settings = {}, status = 200, raw = false) {
    const xhr = { status, ...(raw ? { responseText: body } : { responseJSON: body }) };
    for (const handler of [...listeners.values()]) handler({}, xhr, { type: 'POST', url: '/cas/passwordlessTokenSend', ...settings });
  }
  return {
    context, form, username, code, duplicateUsername, hidden, send, submit, model, modeChanges, listeners,
    run, complete, sendClicks: () => sendClicks, submitClicks: () => submitClicks,
    advance(ms) {
      now += ms;
      for (const [id, timer] of [...timers]) if (timer.at <= now) { timers.delete(id); timer.callback(); }
    },
    finishCooldown() { now += 60000; send.disabled = false; send.textContent = 'Send'; },
    success() { send.disabled = true; send.textContent = 'Sended(60)'; complete({ data: { success: 'fixture-ok' } }); }
  };
}

test('preparing selects SMS without sending or changing hidden official values', () => {
  const p = page();
  assert.equal(p.run('prepare').phase, 'ready');
  assert.deepEqual(p.modeChanges, ['2']);
  assert.equal(p.sendClicks(), 0);
  assert.equal(p.submitClicks(), 0);
  assert.equal(p.hidden.menu.value, '2');
  assert.equal(p.hidden.execution.value, 'fixture-execution');
  assert.equal(p.hidden.event.value, 'fixture-event');
});

test('send fills only fm2 fields, dispatches input/change, and clicks the original send control', () => {
  const p = page();
  const result = p.run('send', 'fixture-account');
  assert.equal(result.phase, 'sending');
  assert.equal(p.username.value, 'fixture-account');
  assert.equal(p.duplicateUsername.value, 'password-form-account');
  assert.deepEqual(p.username.events, ['input', 'change']);
  assert.deepEqual(p.code.events, ['input', 'change']);
  assert.equal(p.sendClicks(), 1);
  assert.equal(p.submitClicks(), 0);
  assert.equal(p.listeners.size, 1);
});

test('pending and server-confirmed cooldown both block retransmission', () => {
  const p = page();
  p.run('send', 'fixture-account');
  p.run('send', 'fixture-account');
  assert.equal(p.sendClicks(), 1);
  p.success();
  const sent = p.run();
  assert.equal(sent.phase, 'sent');
  assert.equal(sent.cooldownSeconds, 60);
  assert.equal(sent.canSend, false);
  assert.equal(p.listeners.size, 0);
  p.run('send', 'fixture-account');
  assert.equal(p.sendClicks(), 1);
  p.finishCooldown();
  assert.equal(p.run().canSend, true);
  assert.equal(p.run().phase, 'ready');
  assert.equal(p.sendClicks(), 1);
});

test('only the exact same-origin official POST can confirm a send', () => {
  const p = page();
  p.run('send', 'fixture-account');
  for (const settings of [
    { type: 'GET' }, { url: '/cas/passwordlessTokenSend/extra' },
    { url: '/cas/passwordlessTokenSend?different=1' },
    { url: 'https://uis.nwpu.edu.cn.evil.example/cas/passwordlessTokenSend' },
    { url: 'https://uis.nwpu.edu.cn:8443/cas/passwordlessTokenSend' },
    { url: 'http://uis.nwpu.edu.cn/cas/passwordlessTokenSend' },
    { url: '/cas/publicKey' }
  ]) {
    p.complete({ data: { success: true } }, settings);
    assert.equal(p.run().phase, 'sending');
    assert.equal(p.listeners.size, 1);
  }
  p.success();
  assert.equal(p.run().phase, 'sent');
});

test('school data.error is a coarse failure and does not claim sent', () => {
  const p = page();
  p.run('send', 'fixture-account');
  p.send.disabled = false;
  p.complete({ data: { error: 'fixture-private-error' } });
  const state = p.run();
  assert.equal(state.phase, 'error');
  assert.equal(state.canSend, true);
  assert.equal(state.cooldownSeconds, 0);
  assert.equal(JSON.stringify(state).includes('fixture-private-error'), false);
});

test('unreadable or ambiguous responses never prove delivery', () => {
  for (const body of ['not-json', '{"data":{}}']) {
    const p = page();
    p.run('send', 'fixture-account');
    p.complete(body, {}, 200, true);
    assert.equal(p.run().phase, 'unknown');
    assert.equal(p.run().canSend, false);
    assert.equal(p.listeners.size, 0);
  }
});

test('HTTP failure overrides a success-shaped response', () => {
  const p = page();
  p.run('send', 'fixture-account');
  p.complete({ data: { success: true } }, {}, 500);
  assert.equal(p.run().phase, 'error');
});

test('a transport interruption is unconfirmed and retains the duplicate-send guard', () => {
  const p = page();
  p.run('send', 'fixture-account');
  p.complete({ data: { success: true } }, {}, 0);
  assert.equal(p.run().phase, 'unknown');
  assert.equal(p.run().canSend, false);
  assert.equal(p.run().cooldownSeconds, 60);
  assert.equal(p.listeners.size, 0);
});

test('a timeout detaches its observer and never resends, even after late success', () => {
  const p = page();
  p.run('send', 'fixture-account');
  p.advance(20000);
  assert.equal(p.run().phase, 'unknown');
  assert.equal(p.run().cooldownSeconds, 40);
  assert.equal(p.listeners.size, 0);
  p.complete({ data: { success: true } });
  assert.equal(p.run().phase, 'unknown');
  p.advance(120000);
  p.run('send', 'fixture-account');
  assert.equal(p.run().canSend, false); // The school-owned control is still disabled.
  assert.equal(p.sendClicks(), 1);
});

test('official disabled/countdown prevents a new observer or a duplicate click', () => {
  const p = page();
  p.send.disabled = true;
  p.send.textContent = 'Sended(32)';
  const status = p.run('prepare');
  assert.equal(status.canSend, false);
  assert.equal(status.cooldownSeconds, 32);
  assert.notEqual(status.phase, 'sent'); // Button text is not proof of delivery.
  p.run('send', 'fixture-account');
  assert.equal(p.sendClicks(), 0);
  assert.equal(p.listeners.size, 0);
});

test('submission fills six digits and clicks the original submit with hidden fields untouched', () => {
  const p = page();
  const state = p.run('submit', 'fixture-account', '123456');
  assert.equal(state.phase, 'submitting');
  assert.equal(p.code.value, '123456');
  assert.equal(p.submitClicks(), 1);
  assert.equal(p.sendClicks(), 0);
  assert.deepEqual(p.code.events, ['input', 'change']);
  assert.equal(p.hidden.execution.value, 'fixture-execution');
  assert.equal(p.hidden.event.value, 'fixture-event');
  p.run('submit', 'fixture-account', '123456');
  assert.equal(p.submitClicks(), 1);
  p.advance(15000);
  assert.equal(p.run().phase, 'verification');
});

test('invalid or incomplete codes and empty accounts never submit', () => {
  for (const code of ['', '12345', '1234567', '12345x', '１２３４５６']) {
    const p = page();
    p.run('submit', 'fixture-account', code);
    assert.equal(p.submitClicks(), 0);
  }
  const p = page();
  p.run('submit', '', '123456');
  p.run('send', '');
  assert.equal(p.submitClicks(), 0);
  assert.equal(p.sendClicks(), 0);
});

test('returning to password restores menu 1 and clears only the SMS fields', () => {
  const p = page();
  p.run('send', 'fixture-account');
  p.code.value = '123456';
  p.run('password');
  assert.equal(p.model.currentMenu, '1');
  assert.equal(p.username.value, '');
  assert.equal(p.code.value, '');
  assert.equal(p.duplicateUsername.value, 'password-form-account');
  assert.equal(p.hidden.execution.value, 'fixture-execution');
  assert.equal(p.sendClicks(), 1);
  assert.equal(p.run().canSend, false);
});

test('foreign pages, foreign actions, absent handlers and malformed forms fail closed', () => {
  for (const options of [
    { origin: 'https://uis.nwpu.edu.cn.evil.example' },
    { origin: 'https://uis.nwpu.edu.cn:8443' }, { origin: 'http://uis.nwpu.edu.cn' },
    { pathname: '/cas/other' }, { action: 'https://evil.example/cas/login' },
    { action: '/cas/other' }, { method: 'get' }, { noForm: true }, { noJquery: true },
    { badHandler: true }, { refuseSwitch: true },
    { missing: 'input[name="execution"]' }, { missing: 'input[name="_eventId"]' },
    { missing: 'input[name="currentMenu"]' }, { missing: '[name="password"]' }
  ]) {
    const p = page(options);
    assert.equal(p.run('send', 'fixture-account').phase, 'unavailable', JSON.stringify(options));
    assert.equal(p.sendClicks(), 0);
    assert.equal(p.submitClicks(), 0);
    assert.equal(p.username.value, '');
  }
});

test('status output contains only coarse phase, timing and action flags', () => {
  const p = page();
  p.run('submit', 'fixture-account', '123456');
  const state = p.run();
  assert.deepEqual(Object.keys(state).sort(), ['canSend', 'canSubmit', 'cooldownSeconds', 'phase']);
  assert.doesNotMatch(JSON.stringify(state), /fixture-account|123456|fixture-execution|fixture-event/);
});

test('reopening SMS on the same document retains its pending send and starts no second listener', () => {
  const p = page();
  p.run('send', 'fixture-account');
  p.run('prepare');
  p.run('send', 'fixture-account');
  assert.equal(p.sendClicks(), 1);
  assert.equal(p.listeners.size, 1);
});

test('a thrown click is an unknown result, with cooldown and no retry', () => {
  const p = page({ throwOnSend: true });
  const state = p.run('send', 'fixture-account');
  assert.equal(state.phase, 'unknown');
  assert.equal(state.canSend, false);
  assert.equal(state.cooldownSeconds, 60);
  assert.equal(p.listeners.size, 0);
  assert.equal(p.sendClicks(), 1);
});
