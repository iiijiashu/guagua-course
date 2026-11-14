package com.example.npucourse.domain.auth

import org.json.JSONObject
import org.json.JSONTokener

/** Only coarse form state crosses back from UIS; phone numbers, codes and tokens stay in its form. */
internal object NwpuSmsFormBridge {
    data class State(
        val phase: String = "preparing",
        val cooldownSeconds: Int = 0,
        val canSend: Boolean = false,
        val canSubmit: Boolean = false
    )

    fun prepareScript(): String = script("prepare")
    fun statusScript(): String = script("status")
    fun sendScript(account: String): String = script("send", account)
    fun submitScript(account: String, code: String): String = script("submit", account, code)
    fun passwordModeScript(): String = script("password")

    fun parse(result: String?): State = runCatching {
        val decoded = JSONTokener(result.orEmpty()).nextValue()
        val value = if (decoded is String) JSONObject(decoded) else decoded as JSONObject
        State(
            phase = value.optString("phase", "unavailable"),
            cooldownSeconds = value.optInt("cooldownSeconds", 0).coerceIn(0, 60),
            canSend = value.optBoolean("canSend", false),
            canSubmit = value.optBoolean("canSubmit", false)
        )
    }.getOrElse { State("unavailable") }

    private fun script(action: String, account: String = "", code: String = ""): String =
        "$FUNCTION(${JSONObject.quote(action)},${JSONObject.quote(account)},${JSONObject.quote(code)})"

    // Keep this function self-contained so the exact injected code can be exercised by offline fixtures.
    private const val FUNCTION = """
        (function(action, account, code) {
          function unavailable() {
            return JSON.stringify({phase:'unavailable',cooldownSeconds:0,canSend:false,canSubmit:false});
          }
          if (location.origin !== 'https://uis.nwpu.edu.cn' || location.pathname !== '/cas/login') return unavailable();
          var form = document.getElementById('fm2');
          if (!form || String(form.method).toUpperCase() !== 'POST') return unavailable();
          var target;
          try { target = new URL(form.action, location.href); } catch (_) { return unavailable(); }
          if (target.origin !== location.origin || target.pathname !== '/cas/login' || target.username || target.password) return unavailable();
          var user = form.querySelector('[name="username"]');
          var token = form.querySelector('[name="password"]');
          var send = form.querySelector('button[onclick*="sendToken("]');
          var submit = form.querySelector('input[type="submit"],button[type="submit"]');
          var menu = form.querySelector('input[name="currentMenu"]');
          if (!user || !token || !send || !submit || !menu || String(menu.value) !== '2' ||
              !form.querySelector('input[name="execution"]') || !form.querySelector('input[name="_eventId"]') ||
              !/\bsendToken\s*\(\s*this\s*\)/.test(send.getAttribute('onclick') || '')) return unavailable();
          var root = document.getElementById('vue_main');
          var vm = root && root.__vue__;
          if (!vm || typeof vm.changeMenu !== 'function') return unavailable();
          var jq = window.jQuery;
          if (typeof jq !== 'function' || typeof window.sendToken !== 'function') return unavailable();

          var state = window.__npucourseSmsForm;
          if (!state || state.form !== form) {
            if (state && typeof state.cleanup === 'function') state.cleanup();
            state = {form:form,phase:'ready',cooldownUntil:0,submissionUntil:0,cleanup:null};
            window.__npucourseSmsForm = state;
          }
          function fill(field, value) {
            field.value = value;
            field.dispatchEvent(new Event('input', {bubbles:true}));
            field.dispatchEvent(new Event('change', {bubbles:true}));
          }
          function snapshot() {
            var now = Date.now();
            var countdown = /\((\d{1,2})\)/.exec(send.textContent || '');
            var officialSeconds = send.disabled && countdown ? Math.min(60, Number(countdown[1])) : 0;
            var seconds = Math.min(60, Math.max(officialSeconds, Math.ceil((state.cooldownUntil - now) / 1000), 0));
            if (state.phase === 'sent' && seconds === 0 && !send.disabled) state.phase = 'ready';
            if (state.phase === 'submitting' && now >= state.submissionUntil) state.phase = 'verification';
            var busy = state.phase === 'sending' || state.phase === 'submitting';
            return JSON.stringify({
              phase:state.phase,
              cooldownSeconds:seconds,
              canSend:!busy && !send.disabled && seconds === 0,
              canSubmit:!busy && !submit.disabled
            });
          }
          if (action === 'password') {
            fill(user, ''); fill(token, '');
            if (String(vm.currentMenu) !== '1') vm.changeMenu('1');
            return snapshot();
          }
          if (action === 'prepare' || action === 'send' || action === 'submit') {
            if (String(vm.currentMenu) !== '2') vm.changeMenu('2');
            if (String(vm.currentMenu) !== '2') return unavailable();
          }
          if (action === 'send') {
            var before = JSON.parse(snapshot());
            if (!before.canSend || !account || account.length > 128) return snapshot();
            // This listener observes only this page's exact official POST. It never copies request data or response bodies.
            var events = jq(document);
            if (!events || typeof events.on !== 'function' || typeof events.off !== 'function') return unavailable();
            state.phase = 'sending';
            state.cooldownUntil = Date.now() + 60000;
            var timer;
            var active = true;
            function cleanup() {
              if (!active) return;
              active = false;
              events.off('ajaxComplete.npucourseSmsForm', completed);
              clearTimeout(timer);
              state.cleanup = null;
            }
            function completed(event, xhr, settings) {
              if (!active || window.__npucourseSmsForm !== state || state.form !== form) return;
              var endpoint;
              try { endpoint = new URL(settings.url, location.href); } catch (_) { return; }
              if (String(settings.type || settings.method || '').toUpperCase() !== 'POST' ||
                  endpoint.origin !== location.origin || endpoint.pathname !== '/cas/passwordlessTokenSend' ||
                  endpoint.search || endpoint.username || endpoint.password) return;
              var phase = 'unknown';
              if (xhr.status === 0) phase = 'unknown';
              else if (xhr.status < 200 || xhr.status >= 300) phase = 'error';
              else {
                try {
                  var response = xhr.responseJSON || JSON.parse(xhr.responseText || '{}');
                  if (response.data && response.data.success) phase = 'sent';
                  else if (response.data && response.data.error) phase = 'error';
                } catch (_) { /* An unreadable response does not prove delivery. */ }
              }
              cleanup();
              state.phase = phase;
              if (phase === 'sent') state.cooldownUntil = Date.now() + 60000;
              if (phase === 'error') state.cooldownUntil = 0;
            }
            state.cleanup = cleanup;
            events.on('ajaxComplete.npucourseSmsForm', completed);
            timer = setTimeout(function() {
              if (!active) return;
              cleanup();
              state.phase = 'unknown';
            }, 20000);
            fill(user, account);
            fill(token, '');
            try { send.click(); } catch (_) { cleanup(); state.phase = 'unknown'; }
            return snapshot();
          }
          if (action === 'submit') {
            var beforeSubmit = JSON.parse(snapshot());
            if (!beforeSubmit.canSubmit || !account || account.length > 128 || !/^\d{6}$/.test(code)) return snapshot();
            fill(user, account); fill(token, code);
            state.phase = 'submitting';
            state.submissionUntil = Date.now() + 15000;
            try { submit.click(); } catch (_) { state.phase = 'verification'; }
            return snapshot();
          }
          return snapshot();
        })
    """
}
