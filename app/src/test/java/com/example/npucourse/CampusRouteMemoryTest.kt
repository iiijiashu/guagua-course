package com.example.npucourse

import com.example.npucourse.domain.auth.CampusNetworkEnvironment
import com.example.npucourse.domain.auth.CampusRoute
import com.example.npucourse.domain.auth.CampusRouteMemory
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class CampusRouteMemoryTest {
    @Test fun explicitOriginBeatsGlobalAndBothExpireOnNetworkChange() {
        val memory = CampusRouteMemory()
        val wifi = CampusNetworkEnvironment(5, wifi = true)
        val ordinary = "https://zizhu.nwpu.edu.cn/"
        val sso = "https://zizhu.nwpu.edu.cn:8900/"
        val unknown = "https://other.nwpu.edu.cn"
        memory.update(wifi)
        memory.preferGlobal(CampusRoute.WebVpn)
        memory.prefer(ordinary, CampusRoute.Direct)
        assertEquals(ordinary, memory.resolve(ordinary))
        assertEquals(NwpuWebVpnRouter.toWebVpn(sso), memory.resolve(sso))
        assertEquals(unknown, memory.resolve(unknown))
        memory.preferGlobal(null)
        assertEquals(sso, memory.resolve(sso))
        memory.preferGlobal(CampusRoute.WebVpn)
        memory.update(wifi.copy(vpn = true))
        assertEquals(sso, memory.resolve(sso))
        memory.preferGlobal(CampusRoute.WebVpn)
        assertEquals(NwpuWebVpnRouter.toWebVpn(ordinary), memory.resolve(ordinary))
    }

    @Test fun routePreferencesSurviveNetworkCapabilityChanges() {
        val entry = "https://ic.nwpu.edu.cn/"
        val wifi = CampusNetworkEnvironment(1L, wifi = true, validated = true)
        val memory = CampusRouteMemory()
        memory.update(wifi)
        memory.prefer(entry, CampusRoute.WebVpn)

        memory.update(wifi.copy(validated = false))
        assertTrue(NwpuWebVpnRouter.isWrapped(memory.resolve(entry)))
        memory.update(wifi.copy(wifi = false, cellular = true))
        assertTrue(NwpuWebVpnRouter.isWrapped(memory.resolve(entry)))
    }
}

