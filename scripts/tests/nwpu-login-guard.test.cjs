const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const source = fs.readFileSync(path.join(__dirname, '../../app/src/main/assets/nwpu-login-guard.js'), 'utf8');

function page({ origin = 'https://uis.nwpu.edu.cn', pathname = '/cas/login', formExists = true } = {}) {
  let resolveRequest, rejectRequest;
  const pending = new Promise((resolve, reject) => { resolveRequest = resolve; rejectRequest = reject; });
  const listeners = {};
  const status = { style: {}, setAttribute() {} };
  const form = { prepend() {}, querySelector() { return null; } };
  const document = {
    querySelector() { return null; },
    getElementById(id) { return id === 'fm1' ? (formExists ? form : null) : id === 'npucourse-login-status' ? null : null; },
    createElement() { return status; },
    addEventListener(type, listener) { listeners[type] = listener; }
  };
  const encrypt = { key: null, setPublicKey(value) { this.key = value.includes('VALID') ? { n: { bitLength: () => 1024 }, e: 65537 } : {}; } };
  let requests = 0;
  const context = { document, location: { origin, pathname }, encryptEnabled: true, encrypt,
    fetch() { requests++; return pending; }, setTimeout() { return 1; }, clearTimeout() {}, AbortController,
  };
  context.window = context;
  vm.runInNewContext(source, context);
  return {
    context, status, encrypt, requestCount: () => requests,
    async respond(ok = true, body = '-----BEGIN PUBLIC KEY-----\nVALID\n-----END PUBLIC KEY-----') {
      resolveRequest({ ok, text: async () => body });
      for (let i = 0; i < 10; i++) await Promise.resolve();
    },
    async fail() { rejectRequest(new Error('network')); for (let i = 0; i < 10; i++) await Promise.resolve(); },
    event(type = 'click', passwordForm = true, key) {
      let blocked = false;
      const target = { closest(selector) {
        if (selector === '#fm1') return passwordForm ? form : null;
        return selector.includes('button') || selector.includes('submit') ? {} : null;
      } };
      listeners[type]?.({ type, target, key, preventDefault() { blocked = true; }, stopImmediatePropagation() {} });
      return blocked;
    },
    reinject() { vm.runInNewContext(source, context); }
  };
}

test('blocks password click and Enter while the official public key request is pending', () => {
  const p = page();
  assert.equal(p.event(), true);
  assert.equal(p.event('keydown', true, 'Enter'), true);
  assert.equal(p.event('keydown', true, 'a'), false);
  assert.equal(p.event('submit'), true);
  assert.equal(p.encrypt.key, null);
});
test('permits official password flow only after a parsed server key is ready', async () => {
  const p = page(); await p.respond();
  assert.equal(p.context.__npucourseLoginGuard.state, 'ready');
  assert.equal(p.event(), false);
  assert.ok(p.encrypt.key.n);
});
test('an HTTP error containing a key-shaped body still blocks submission', async () => {
  const p = page(); await p.respond(false);
  assert.equal(p.event(), true);
  assert.equal(p.context.__npucourseLoginGuard.state, 'failed');
});
test('malformed key and failed network never generate a local replacement key', async () => {
  for (const failure of ['malformed', 'network']) {
    const p = page();
    if (failure === 'network') await p.fail(); else await p.respond(true, '<html>error</html>');
    assert.equal(p.event(), true);
    assert.equal(p.context.__npucourseLoginGuard.state, 'failed');
    assert.equal(p.encrypt.key, null);
  }
});
test('SMS and QR forms remain usable while password key is unavailable', () => {
  const p = page(); assert.equal(p.event('submit', false), false);
});
test('does not fetch or inject into another origin, port, or UIS page', () => {
  for (const options of [
    { origin: 'https://uis.nwpu.edu.cn.evil.example' },
    { origin: 'http://uis.nwpu.edu.cn' },
    { origin: 'https://uis.nwpu.edu.cn:8443' },
    { pathname: '/cas/other' }, { formExists: false }
  ]) assert.equal(page(options).requestCount(), 0);
});
test('repeated page-finished notifications do not restart the key request', () => {
  const p = page(); p.reinject(); assert.equal(p.requestCount(), 1);
});
