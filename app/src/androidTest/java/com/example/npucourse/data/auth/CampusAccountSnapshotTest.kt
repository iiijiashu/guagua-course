package com.example.npucourse.data.auth

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.data.preferences.CampusLifeStore
import com.example.npucourse.domain.campuslife.BalanceUnit
import com.example.npucourse.domain.campuslife.CampusBalance
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CampusAccountSnapshotTest {
    @Test
    fun accountChangeRejectsLateBalanceAndLogoutClearsSnapshot() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val preferences = context.getSharedPreferences("campus_life", 0)
        val original = preferences.getString("network", null)
        val originalRevision = preferences.getLong("network-account-revision", 0)
        val store = CampusLifeStore(context)
        val balanceA = CampusBalance("12.30", BalanceUnit.YUAN, 123)
        try {
            val requestA = store.networkAccountRevision
            assertTrue(store.saveNetworkIfCurrent(requestA, balanceA))
            store.invalidateNetworkAccount()
            assertNull(store.network)
            assertFalse(store.saveNetworkIfCurrent(requestA, balanceA))
            val requestB = store.networkAccountRevision
            assertTrue(store.saveNetworkIfCurrent(requestB, balanceA.copy(amount = "45.60")))
            instrumentation.runOnMainSync { NwpuWebViewPool.logoutAll(context) }
            assertNull(store.network)
            assertFalse(store.saveNetworkIfCurrent(requestB, balanceA))
        } finally {
            preferences.edit().putString("network", original)
                .putLong("network-account-revision", originalRevision).commit()
        }
    }
}
