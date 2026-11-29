package com.example.npucourse.domain.campus

import com.example.npucourse.domain.auth.NwpuWebVpnRouter

object MobileWebAdaptation {
    private val hosts = setOf("lost-found", "secondhand-market", "xsgl", "baoxiu", "art-reservation",
        "mail", "opac", "jwxt", "zizhu", "print", "ecampus").map { "$it.nwpu.edu.cn" }.toSet()

    fun adaptationScript(url: String?): String {
        val host = NwpuWebVpnRouter.host(url)?.takeIf { it in hosts } ?: return ""
        return """
            (function(){
              if(!${NwpuWebVpnRouter.originGuard(host)} || !document.head || !document.body)return;
              var meta=document.querySelector('meta[name="viewport"]') || document.head.appendChild(document.createElement('meta'));
              meta.name='viewport'; meta.content='width=device-width,initial-scale=1,maximum-scale=2,user-scalable=yes';
              if(!document.getElementById('npu-mobile-layout')){
                var css=document.head.appendChild(document.createElement('style')); css.id='npu-mobile-layout';
                css.textContent='@media(max-width:800px){html,body,#app,main,.container,.wrapper,[style*="min-width"]{min-width:auto!important;max-width:100vw!important} .npu-wide-table{overflow-x:auto;max-width:100%;} .npu-pc-sidebar{position:static!important;width:auto!important;max-height:25vh;overflow:auto} .npu-pc-sidebar~main{margin-left:0!important}}';
              }
              document.querySelectorAll('aside,nav,[role="navigation"],.sidebar').forEach(function(el){
                if(getComputedStyle(el).position==='fixed')el.classList.add('npu-pc-sidebar');
              });
              document.querySelectorAll('table').forEach(function(table){
                var parent=table.parentElement;
                if(!parent || parent.classList.contains('npu-wide-table') || table.scrollWidth<=document.documentElement.clientWidth)return;
                var wrapper=document.createElement('div'); wrapper.className='npu-wide-table';
                parent.insertBefore(wrapper,table); wrapper.appendChild(table);
              });
            })()
        """.trimIndent()
    }
}
