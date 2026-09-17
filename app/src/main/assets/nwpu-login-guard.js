(function () {
  // Run only inside the official password form. Never export credentials to Android.
  if (location.origin !== 'https://uis.nwpu.edu.cn' || location.pathname !== '/cas/login') return 'not-login';
  // The desktop UIS template places a 300px login panel outside a phone viewport.
  // Keep the official forms, QR and MFA handlers, but bring that panel into view.
  var panel = document.querySelector('.sw-login-main');
  if (panel && panel.parentElement) {
    panel.parentElement.style.cssText = 'position:absolute;top:8px;left:50%;transform:translateX(-50%);width:min(360px, calc(100vw - 16px));height:auto;overflow:visible;z-index:5';
    panel.style.cssText = 'position:relative;top:0;left:0;transform:none;width:100%;margin:0';
  }
  var form = document.getElementById('fm1');
  if (!form || window.encryptEnabled !== true) return 'not-password';
  if (window.__npucourseLoginGuard) return window.__npucourseLoginGuard.state;
  var guard = window.__npucourseLoginGuard = { state: 'loading' };
  var notice = document.createElement('div');
  notice.id = 'npucourse-login-status';
  notice.setAttribute('role', 'status');
  notice.setAttribute('aria-live', 'polite');
  notice.style.cssText = 'font-size:13px;line-height:1.5;padding:8px;color:#874300;background:#fff4df;border-radius:6px;margin-bottom:8px';
  form.prepend(notice);
  function message(text) { notice.textContent = text; notice.style.display = text ? 'block' : 'none'; }
  function ready() { return guard.state === 'ready'; }
  function blocked() {
    message(guard.state === 'failed'
      ? '登录加密参数加载失败，尚未提交密码。请重新打开登录页，或使用扫码登录。'
      : '正在获取学校登录加密参数，请稍后再点登录。');
  }
  function intercept(event) {
    if (ready() || !event.target || !event.target.closest || !event.target.closest('#fm1')) return;
    if (event.type === 'keydown' && event.key !== 'Enter') return;
    if (event.type === 'click' && !event.target.closest('button, input[type="button"], input[type="submit"]')) return;
    event.preventDefault();
    event.stopImmediatePropagation();
    blocked();
  }
  ['click', 'keydown', 'submit'].forEach(function (type) { document.addEventListener(type, intercept, true); });
  // The official click handler delays MFA detection. Guard that entry too, including
  // a click already queued while the page-finished callback was being delivered.
  if (typeof window.mfaDetect === 'function') {
    var officialMfaDetect = window.mfaDetect;
    window.mfaDetect = function () {
      if (!ready()) { blocked(); return false; }
      return officialMfaDetect.apply(this, arguments);
    };
  }
  if (window.jQuery) {
    window.jQuery(document).ajaxComplete(function (_, xhr, settings) {
      if (!settings || settings.url !== '/cas/mfa/detect') return;
      var result = xhr.responseJSON;
      if (xhr.status < 200 || xhr.status >= 300 || !result || result.code !== 0) {
        message('学校的登录验证未通过或请求失败。可重新打开登录页后重试，或使用校园 App 扫码登录。');
      }
    });
  }
  blocked();
  var controller = new AbortController();
  var expired = false;
  var timeout = setTimeout(function () {
    expired = true;
    controller.abort();
    guard.state = 'failed';
    blocked();
  }, 12000);
  fetch('/cas/jwt/publicKey', { credentials: 'same-origin', cache: 'no-store', signal: controller.signal })
    .then(function (response) {
      if (!response.ok) throw new Error('key-request-failed');
      return response.text();
    })
    .then(function (pem) {
      if (expired) return;
      if (pem.length > 8192 || !/^\s*-----BEGIN PUBLIC KEY-----[\s\S]+-----END PUBLIC KEY-----\s*$/.test(pem)) throw new Error('invalid-key');
      if (!window.encrypt || typeof window.encrypt.setPublicKey !== 'function') throw new Error('missing-encryptor');
      window.encrypt.setPublicKey(pem);
      // Do not call getKey(): JSEncrypt generates a random keypair when no key exists.
      var key = window.encrypt.key;
      if (!key || !key.n || typeof key.n.bitLength !== 'function' || key.n.bitLength() < 1024 || !key.e) throw new Error('invalid-key');
      guard.state = 'ready';
      clearTimeout(timeout);
      message('');
    })
    .catch(function () {
      clearTimeout(timeout);
      guard.state = 'failed';
      blocked();
    });
  return guard.state;
})();
