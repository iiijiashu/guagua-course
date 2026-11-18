package com.example.npucourse.ui.screens.parcels

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.npucourse.domain.campus.officialLockerUrl

internal object ParcelServiceLinks {
    private const val PDD_PACKAGE = "com.xunmeng.pinduoduo"
    private const val PDD_ROUTE = "pinduoduo://com.xunmeng.pinduoduo/mdkd/package"
    private const val PDD_WEB = "https://m.pinduoduo.net/mdkd/package?entry_source=18&extra_params=from_wx_jump%3D1&p_channel=0"
    private const val FCBOX_RECEIVE_PAGE = "https://fcbox.com/pages/express-admin/my-receive.html?type=2"
    private const val TAOBAO_PACKAGE = "com.taobao.taobao"
    private const val TAOBAO_WEB =
        "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code"

    fun pinduoduo(context: Context, identity: Boolean): String? {
        val route = if (identity) "$PDD_ROUTE?tab=ID_CODE&entry_source=11" else PDD_ROUTE
        if (openUrl(context, route, PDD_PACKAGE)) return null
        if (openApp(context, PDD_PACKAGE)) return "请在拼多多打开「我的快递」"
        return if (openUrl(context, PDD_WEB)) null else "未能打开拼多多，请在拼多多查看待取快递"
    }

    fun taobaoIdentity(context: Context): String? {
        val uri = Uri.Builder().scheme("taobao").authority("m.taobao.com")
            .path("/tbopen/index.html").appendQueryParameter("h5Url", TAOBAO_WEB).build()
        if (openUrl(context, uri.toString(), TAOBAO_PACKAGE)) return null
        if (openApp(context, TAOBAO_PACKAGE)) return "在淘宝搜索「我的驿站」查看身份码"
        return "请安装或更新淘宝，然后搜索「我的驿站」查看身份码"
    }

    fun cainiao(context: Context): String? =
        if (openApp(context, "com.cainiao.wireless")) null else "未能打开菜鸟，请确认已安装"

    fun fengchao(context: Context): String? =
        if (openUrl(context, FCBOX_RECEIVE_PAGE)) null else "请用微信或支付宝扫一扫丰巢柜机码"

    fun locker(context: Context, raw: String): String? {
        val url = officialLockerUrl(raw)
        return if (url != null && openUrl(context, url)) null else "请用微信或支付宝扫一扫柜机上的二维码"
    }

    private fun openUrl(context: Context, url: String, targetPackage: String? = null): Boolean =
        launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(targetPackage))

    private fun openApp(context: Context, targetPackage: String): Boolean =
        context.packageManager.getLaunchIntentForPackage(targetPackage)?.let { launch(context, it) } ?: false

    private fun launch(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
