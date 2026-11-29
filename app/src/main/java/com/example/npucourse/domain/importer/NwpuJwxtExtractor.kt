package com.example.npucourse.domain.importer

import android.net.Uri
import android.webkit.WebView
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.auth.NwpuAuthContextWaiter
import com.example.npucourse.domain.model.ScheduleProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.time.ZoneId
import kotlin.coroutines.resume

/** Read-only, same-origin adapter for the verified 翱翔教务 print-data request. */
object NwpuJwxtExtractor {
    private const val OFFICIAL_HOST = "jwxt.nwpu.edu.cn"
    private const val EXTRACT_TIMEOUT_MILLIS = 9_000L
    private const val POLL_INTERVAL_MILLIS = 150L

    private const val START_EXTRACTOR_JS = """
        (function() {
            window.__npucourseExtractResult = null;
            function finish(value) {
                if (window.__npucourseExtractResult === null) {
                    window.__npucourseExtractResult = JSON.stringify(value);
                }
            }
            function cleanId(value) {
                value = String(value || "").trim();
                return /^\d{1,20}$/.test(value) ? value : null;
            }
            try {
                var origin = window.location.origin;
                if (origin !== "https://jwxt.nwpu.edu.cn" &&
                    origin !== "https://https-jwxt-nwpu-edu-cn-443.webvpn.nwpu.edu.cn") {
                    finish({ok:false, code:"UNSUPPORTED_PAGE"});
                    return "rejected";
                }
                var courseWindow = null;
                if (window.location.pathname.indexOf("/student/for-std/course-table") === 0) {
                    courseWindow = window;
                } else {
                    var iframe = document.querySelector('iframe[src="/student/for-std/course-table"], iframe[src^="/student/for-std/course-table?"]');
                    if (iframe && iframe.contentWindow && iframe.contentDocument) {
                        courseWindow = iframe.contentWindow;
                    }
                }
                if (!courseWindow || courseWindow.location.origin !== origin) {
                    finish({ok:false, code:"MISSING_PAGE_CONTEXT"});
                    return "missing-course-page";
                }
                // These are the official page's current identity and selected semester.
                // cs-course-select-student-id is written by a browser extension, not JWXT;
                // it is absent in a fresh WebView and can refer to a previous account.
                var studentId = cleanId(courseWindow.dataId);
                var semesterSelect = courseWindow.document.getElementById("allSemesters");
                var semesterId = semesterSelect && semesterSelect.tagName === "SELECT" &&
                    semesterSelect.selectedOptions.length === 1 ? cleanId(semesterSelect.value) : null;
                if (!studentId || !semesterId) {
                    finish({ok:false, code:"MISSING_PAGE_CONTEXT"});
                    return "missing-identifiers";
                }
                var path = "/student/for-std/course-table/semester/" + semesterId + "/print-data/" + studentId;
                fetch(path, {
                    method: "GET",
                    credentials: "same-origin",
                    mode: "same-origin",
                    redirect: "follow",
                    headers: {"Accept":"application/json, text/plain;q=0.9"}
                }).then(function(response) {
                    var finalUrl = new URL(response.url, window.location.origin);
                    if (finalUrl.origin !== origin) {
                        throw {code:"AUTH_REQUIRED"};
                    }
                    if (response.status === 401 || response.status === 403) {
                        throw {code:"AUTH_REQUIRED"};
                    }
                    if (!response.ok) {
                        throw {code:"REMOTE_ERROR", status:response.status};
                    }
                    var declaredLength = Number(response.headers.get("Content-Length") || "0");
                    if (declaredLength > 3000000) {
                        throw {code:"RESPONSE_TOO_LARGE"};
                    }
                    return response.text();
                }).then(function(body) {
                    if (body.length > 1000000) {
                        throw {code:"RESPONSE_TOO_LARGE"};
                    }
                    var prefix = body.slice(0, 4096).toLowerCase();
                    if (prefix.indexOf('type="password"') >= 0 ||
                        prefix.indexOf("cas/login") >= 0 ||
                        prefix.indexOf("统一身份认证") >= 0) {
                        throw {code:"AUTH_REQUIRED"};
                    }
                    finish({ok:true, payload:body});
                }).catch(function(error) {
                    finish({
                        ok:false,
                        code:error && error.code ? error.code : "REMOTE_ERROR",
                        status:error && error.status ? error.status : 0
                    });
                });
                return "started";
            } catch (error) {
                finish({ok:false, code:"MISSING_PAGE_CONTEXT"});
                return "failed";
            }
        })();
    """

    private const val READ_EXTRACTOR_JS = """
        (function() {
            var value = window.__npucourseExtractResult;
            if (value !== null && typeof value !== "undefined") {
                window.__npucourseExtractResult = null;
                return value;
            }
            return null;
        })();
    """

    suspend fun extractFromWebView(
        webView: WebView,
        semesterId: Long,
        semesterStartMillis: Long,
        semesterTotalWeeks: Int,
        scheduleProfile: ScheduleProfile,
        localZone: ZoneId = ZoneId.systemDefault()
    ): NwpuExtractionResult {
        val envelope = withContext(Dispatchers.Main.immediate) {
            validateCurrentPage(webView.url)
            try {
                withTimeout(EXTRACT_TIMEOUT_MILLIS) {
                    val expectedUrl = requireNotNull(webView.url)
                    if (!NwpuAuthContextWaiter.awaitReady(webView, expectedUrl)) {
                        throw NwpuExtractException(NwpuExtractFailureReason.MISSING_PAGE_CONTEXT,
                            "学校课表初始化未完成或页面已改变；本地课表未修改")
                    }
                    evaluate(webView, START_EXTRACTOR_JS)
                    while (true) {
                        val raw = evaluate(webView, READ_EXTRACTOR_JS)
                        withContext(Dispatchers.Default) {
                            decodeJavascriptString(raw)
                        }?.let { return@withTimeout it }
                        delay(POLL_INTERVAL_MILLIS)
                    }
                    error("unreachable")
                }
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                throw NwpuExtractException(
                    NwpuExtractFailureReason.TIMEOUT,
                    "读取教务课表超时，请检查网络后重试；本地课表未修改"
                )
            }
        }
        return withContext(Dispatchers.Default) {
            val payload = parseEnvelope(envelope)
            NwpuPrintDataParser.parse(
                payload = payload,
                semesterId = semesterId,
                semesterStartMillis = semesterStartMillis,
                semesterTotalWeeks = semesterTotalWeeks,
                scheduleProfile = scheduleProfile,
                localZone = localZone
            )
        }
    }

    private fun validateCurrentPage(rawUrl: String?) {
        val uri = rawUrl?.let(Uri::parse)
            ?: throw NwpuExtractException(
                NwpuExtractFailureReason.MISSING_PAGE_CONTEXT,
                "教务页面尚未加载完成，请稍后重试"
            )
        if (NwpuWebVpnRouter.host(rawUrl) != OFFICIAL_HOST) {
            throw NwpuExtractException(
                if (uri.host?.endsWith(".nwpu.edu.cn", ignoreCase = true) == true) {
                    NwpuExtractFailureReason.AUTH_REQUIRED
                } else {
                    NwpuExtractFailureReason.UNSUPPORTED_PAGE
                },
                "请先在当前窗口登录并进入翱翔教务的【我的课表】"
            )
        }
    }

    private suspend fun evaluate(webView: WebView, script: String): String? =
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value ->
                if (continuation.isActive) continuation.resume(value)
            }
        }

    private fun decodeJavascriptString(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return try {
            when (val value = JSONTokener(raw).nextValue()) {
                is String -> value
                else -> value?.toString()
            }
        } catch (_: JSONException) {
            null
        }
    }

    private fun parseEnvelope(raw: String): String {
        val envelope = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            throw NwpuExtractException(
                NwpuExtractFailureReason.PARSE_FAILED,
                "教务返回结果无法解析，本地课表未修改"
            )
        }
        if (envelope.optBoolean("ok", false)) {
            return envelope.optString("payload").takeIf(String::isNotEmpty)
                ?: throw NwpuExtractException(
                    NwpuExtractFailureReason.PARSE_FAILED,
                    "教务未返回课表内容，本地课表未修改"
                )
        }
        val reason = when (envelope.optString("code")) {
            "AUTH_REQUIRED" -> NwpuExtractFailureReason.AUTH_REQUIRED
            "UNSUPPORTED_PAGE" -> NwpuExtractFailureReason.UNSUPPORTED_PAGE
            "MISSING_PAGE_CONTEXT" -> NwpuExtractFailureReason.MISSING_PAGE_CONTEXT
            "RESPONSE_TOO_LARGE" -> NwpuExtractFailureReason.RESPONSE_TOO_LARGE
            else -> NwpuExtractFailureReason.REMOTE_ERROR
        }
        val message = when (reason) {
            NwpuExtractFailureReason.AUTH_REQUIRED -> "登录状态已失效，请重新登录翱翔教务"
            NwpuExtractFailureReason.UNSUPPORTED_PAGE -> "仅支持从 jwxt.nwpu.edu.cn 官方教务页面抓取"
            NwpuExtractFailureReason.MISSING_PAGE_CONTEXT -> "请先在翱翔教务中打开【我的课表】并选择学期"
            NwpuExtractFailureReason.RESPONSE_TOO_LARGE -> "教务返回数据超过安全上限，本地课表未修改"
            else -> "教务课表请求失败，请检查网络或稍后重试；本地课表未修改"
        }
        throw NwpuExtractException(reason, message)
    }
}
