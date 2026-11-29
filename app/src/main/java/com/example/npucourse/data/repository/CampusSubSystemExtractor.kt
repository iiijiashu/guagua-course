package com.example.npucourse.data.repository

import android.webkit.WebView
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.campus.field
import com.example.npucourse.domain.campus.objects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

data class CampusFeedItem(val title: String, val subtitle: String = "", val statusTag: String = "",
    val timeText: String = "", val locationText: String = "", val imageUrl: String = "",
    val detailHint: String = "", val clickIndex: Int = -1)

data class CampusPageAction(val label: String, val clickIndex: Int)
data class CampusSubSystemPage(val title: String, val items: List<CampusFeedItem>, val actions: List<CampusPageAction>,
    val isAuthenticated: Boolean, val isLoginPage: Boolean = false)

object CampusSubSystemExtractor {
    private val hosts = setOf("lost-found", "xsgl", "baoxiu", "secondhand-market", "art-reservation", "mail")
        .map { "$it.nwpu.edu.cn" }.toSet()
    private val nextIndex = AtomicInteger()

    suspend fun extractFeed(view: WebView, host: String): CampusSubSystemPage {
        val empty = CampusSubSystemPage("", emptyList(), emptyList(), false)
        if (host !in hosts) return empty
        val first = nextIndex.getAndAdd(256)
        val page = view.campusDocument(host, """
            var visible=e=>e && e.getClientRects().length && !e.closest('[hidden],[aria-hidden=true]') &&
                getComputedStyle(e).visibility!=='hidden' && getComputedStyle(e).opacity!=='0';
            var text=e=>(e && e.innerText || '').trim();
            delete window.__npuFeedActions;
            var title=document.title || '';
            var hasLoginDom=Array.from(document.querySelectorAll('input[type=password],form[action*="/cas/login"]')).some(visible) ||
               /(?:统一身份认证|用户登录|请先登录)/.test(title) || /^(登录|立即登录|请先登录)$/.test(text(document.body));
            if(hasLoginDom) return {title:title,authenticated:false,loginPage:true};
            if(document.readyState==='loading') return {title:title,authenticated:false,loginPage:false};
            var refs={},index=$first;
            function bind(el){if(!el)return -1;refs[index]={el:el,text:text(el),href:el.getAttribute('href')};return index++;}
            var actions=[],items=[];
            document.querySelectorAll('button,a,[role=button],input[type=button]').forEach(el=>{
              var label=text(el)||el.value;
              if(actions.length<16 && visible(el) && !el.disabled && /^(发布|申请|报修|新增|新建|发起|写信|预约|立即预约|报名|抢票)/.test(label))
                actions.push({label:label.slice(0,60),clickIndex:bind(el)});
            });
            var rows='article,[role=listitem],tbody tr,main li,.card,.list-item,li';
            document.querySelectorAll(rows).forEach(el=>{
              if(items.length>=100 || !visible(el) || el.querySelector(rows) || el.closest('nav,header,aside,thead'))return;
              var lines=text(el).split(/\n+/).map(v=>v.trim()).filter(Boolean);
              if(!lines.length)return;
              var link=el.querySelector('a[href],button,[role=button]') || (el.onclick || el.matches('[role=listitem],tr,li,.card,.list-item') ? el : null);
              var headline=text(el.querySelector('h1,h2,h3,h4,[role=heading]'))||lines[0];
              var img=el.querySelector('img'),image='';
              if(img){try{var u=new URL(img.currentSrc||img.src,location.href);if(u.origin===location.origin)image=u.href;}catch(e){}}
              items.push({title:headline.slice(0,160),subtitle:lines.filter(v=>v!==headline).slice(0,2).join(' · ').slice(0,240),
                statusTag:lines.find(v=>/^(待处理|已完成|已发布|处理中|已结束|待审批|已通过)$/.test(v))||'',
                timeText:text(el.querySelector('time')) || lines.find(v=>/\d{4}[-/.年]\d{1,2}/.test(v))||'',
                locationText:lines.find(v=>/^(地点|位置|校区)[:：]/.test(v))||'',imageUrl:image,
                detailHint:el.getAttribute('title')||'',clickIndex:bind(link)});
            });
            var loginLink=Array.from(document.querySelectorAll('a,button')).some(el=>visible(el)&&/^(请先登录|立即登录|登录)$/.test(text(el)));
            var logout=Array.from(document.querySelectorAll('a[href],button,[role=button],input[type=button]')).some(el=>
                visible(el) && !el.disabled && el.getAttribute('aria-disabled')!=='true' &&
                ([text(el),el.value,el.getAttribute('aria-label'),el.title].some(v=>/^(退出登录|安全退出|注销登录|退出系统|注销|sign out|log out)$/i.test(v||'')) ||
                 (el.tagName==='A' && el.origin===location.origin && /\/(?:logout|signout)\/?$/i.test(el.pathname))));
            var account=Array.from(document.querySelectorAll('[data-current-user-id]')).some(el=>
                visible(el) && /^[a-z0-9_-]{1,64}$/i.test(el.getAttribute('data-current-user-id')||'') &&
                !/^(0|null|undefined|guest|anonymous)$/i.test(el.getAttribute('data-current-user-id')));
            var authenticated=!loginLink && (logout || account);
            if(authenticated)window.__npuFeedActions={href:location.href,refs:refs};
            return {title:title,items:items,actions:actions,authenticated:authenticated,loginPage:loginLink && !items.length};
        """.trimIndent()) ?: return empty
        return parseFeed(page)
    }

    internal fun parseFeed(page: org.json.JSONObject): CampusSubSystemPage {
        val authenticated = page.optBoolean("authenticated") && !page.optBoolean("loginPage")
        return CampusSubSystemPage(page.field("title"), page.optJSONArray("items")?.objects().orEmpty().map {
            CampusFeedItem(it.field("title"), it.field("subtitle"), it.field("statusTag"), it.field("timeText"),
                it.field("locationText"), it.field("imageUrl"), it.field("detailHint"), if (authenticated) it.optInt("clickIndex", -1) else -1)
        }, if (authenticated) page.optJSONArray("actions")?.objects().orEmpty().map {
            CampusPageAction(it.field("label"), it.getInt("clickIndex"))
        } else emptyList(), authenticated, page.optBoolean("loginPage"))
    }

    /** 检查非卡片子系统当前文档是否已完成认证并进入业务页面（须可见且可交互，排除空白页、维护页、登录页与静态说明）。 */
    suspend fun isAuthenticatedDocument(view: WebView, host: String): Boolean {
        val page = view.campusDocument(host, """
            var visible=e=>!!(e && e.getClientRects().length && getComputedStyle(e).visibility!=='hidden');
            var interactive=el=>{
              if(!el || el.disabled || el.getAttribute('aria-disabled')==='true')return false;
              var tag=el.tagName;
              if(/^H[1-6]$/.test(tag) || tag==='BODY' || tag==='HTML')return false;
              if(tag==='BUTTON' || tag==='SELECT' || tag==='TEXTAREA')return true;
              if(tag==='INPUT' && (el.type||'').toLowerCase()!=='hidden')return true;
              if(tag==='A' && (el.hasAttribute('href') || typeof el.onclick==='function' || el.hasAttribute('onclick')))return true;
              var role=(el.getAttribute('role')||'').toLowerCase();
              if(/^(button|link|menuitem|tab)$/.test(role))return true;
              if(typeof el.onclick==='function' || el.hasAttribute('onclick'))return true;
              var ti=el.getAttribute('tabindex');
              if(ti!==null && ti!=='-1')return true;
              return (tag==='DIV' || tag==='SPAN' || tag==='LI') && getComputedStyle(el).cursor==='pointer';
            };
            var text=e=>(e && e.innerText || '').trim();
            var title=document.title || '';
            if(document.readyState==='loading' || !document.body)return {ok:false};
            var bodyText=text(document.body);
            if((title || bodyText) && /服务维护|系统维护|系统升级|正在维护|502 Bad Gateway|503 Service|404 Not Found|页面不存在|访问出错|系统异常/.test(title+' '+bodyText.slice(0,400)))
              return {ok:false};
            var hasLoginDom=Array.from(document.querySelectorAll('input[type=password],form[action*="/cas/login"]')).some(visible) ||
               /(?:统一身份认证|用户登录|请先登录)/.test(title) || /^(登录|立即登录|请先登录)$/.test(bodyText);
            var loginLink=Array.from(document.querySelectorAll('a,button,[role=button]')).some(el=>visible(el)&&/^(请先登录|立即登录|登录)$/.test(text(el)));
            if(hasLoginDom || loginLink)return {ok:false};
            var ctrlSel='a,button,input[type=button],input[type=submit],[role=button],[role=link],[role=menuitem],[role=tab],[onclick],[tabindex],[class*="logout"],[class*="signout"],[id*="logout"],[href*="logout"],[href*="signout"],[id*="inbox"],[class*="inbox"],[id*="compose"],[class*="compose"]';
            var authLabel=/^(?:退出登录|安全退出|注销|退出系统|退出|写信|收件箱|发件箱|草稿箱|已发送|个人中心|我的邮箱|我的申请|修改密码)$/;
            var authClass=/(?:^|[-_\s])(logout|signout|inbox|compose)(?:$|[-_\s])/i;
            var hasAuthControl=Array.from(document.querySelectorAll(ctrlSel)).some(el=>{
              if(!visible(el) || !interactive(el))return false;
              var t=text(el), aria=(el.getAttribute('aria-label')||'').trim(), ttl=(el.getAttribute('title')||'').trim();
              if(authLabel.test(t) || authLabel.test(aria) || authLabel.test(ttl))return true;
              var href=el.getAttribute('href')||'';
              if(/logout|signout/i.test(href))return true;
              var cls=(typeof el.className==='string'?el.className:'')+' '+(el.id||'');
              return authClass.test(cls);
            });
            return {ok:hasAuthControl};
        """.trimIndent()) ?: return false
        return page.optBoolean("ok")
    }

    suspend fun triggerAction(view: WebView, clickIndex: Int): Boolean = withContext(Dispatchers.Main.immediate) {
        val host = NwpuWebVpnRouter.host(view.url)?.takeIf { it in hosts } ?: return@withContext false
        view.campusDocument(host, """
            var page=window.__npuFeedActions,ref=page && page.refs[$clickIndex],el=ref && ref.el;
            if(!el || page.href!==location.href || !el.isConnected || el.disabled || !el.getClientRects().length)return {ok:false};
            if((el.innerText||'').trim()!==ref.text || el.getAttribute('href')!==ref.href)return {ok:false};
            el.click();return {ok:true};
        """.trimIndent())?.optBoolean("ok") == true
    }
}
