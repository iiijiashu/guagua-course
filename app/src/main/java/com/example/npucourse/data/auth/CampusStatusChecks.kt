package com.example.npucourse.data.auth

import android.content.Context
import com.example.npucourse.data.cainiao.CainiaoApiException
import com.example.npucourse.data.cainiao.CainiaoAuthException
import com.example.npucourse.data.cainiao.CainiaoRepository
import com.example.npucourse.data.preferences.CampusDisplayStore
import com.example.npucourse.data.preferences.CampusListDisplay
import com.example.npucourse.data.repository.OfficialBusBookingRepository
import com.example.npucourse.data.repository.OfficialCampusLifeRepository
import com.example.npucourse.data.repository.OfficialCardAccountRepository
import com.example.npucourse.data.repository.OfficialClassroomRepository
import com.example.npucourse.data.repository.OfficialClassroomWebTransport
import com.example.npucourse.data.repository.OfficialIcSpaceRepository
import com.example.npucourse.domain.auth.NwpuAuthContextWaiter
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.auth.NwpuSession
import com.example.npucourse.domain.auth.NwpuWebVpnRouter
import com.example.npucourse.domain.campus.CampusChannel
import com.example.npucourse.domain.campus.CampusChannelReporter
import com.example.npucourse.domain.campus.CampusChannelState
import com.example.npucourse.domain.campus.CampusGroupProbe
import com.example.npucourse.domain.campus.CampusHostGroup
import com.example.npucourse.domain.campuslife.CampusBalanceParser
import com.example.npucourse.domain.importer.NwpuExamWebExtractor
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal data class CampusChannelOutcome(val state: CampusChannelState, val note: String? = null)
internal class CampusStatusChecks(
    private val context: Context,
    private val classrooms: () -> OfficialClassroomRepository,
    private val parcelSync: suspend () -> Unit = {},
) : CampusGroupProbe {
    private val bus = OfficialBusBookingRepository()
    private val card = OfficialCardAccountRepository()
    private val library = OfficialIcSpaceRepository()
    private val life = OfficialCampusLifeRepository(context)
    private val display = CampusDisplayStore(context)
    private val cainiao by lazy { CainiaoRepository(context) }

    suspend fun check(channel: CampusChannel): CampusChannelState =
        probeGroup(CampusHostGroup.entries.single { channel in it.channels }, setOf(channel)).getValue(channel)

    suspend fun probeGroup(group: CampusHostGroup, targets: Set<CampusChannel>): Map<CampusChannel, CampusChannelState> =
        buildMap { probeGroup(group, targets) { channel, state, _ -> put(channel, state) } }

    override suspend fun probeGroup(
        group: CampusHostGroup, targets: Set<CampusChannel>, report: CampusChannelReporter,
    ): Unit = withContext(Dispatchers.Main.immediate) {
        require(group.channels.containsAll(targets))
        val remaining = targets.toMutableSet()
        val session = NwpuSession.events.value
        val revision = NwpuSession.accountChanges.value
        val networkRevision = life.store.networkAccountRevision

        fun requireCurrent() {
            if (session != NwpuSession.events.value || revision != NwpuSession.accountChanges.value)
                throw CampusProbeFailure(CampusChannelState.Deferred, "页面使用中，稍后重试")
        }
        suspend fun record(channel: CampusChannel, outcome: CampusChannelOutcome) {
            currentCoroutineContext().ensureActive()
            requireCurrent()
            if (remaining.remove(channel)) {
                if (outcome.state == CampusChannelState.Ready && channel in authenticatedChannels) NwpuSession.markVerified()
                report(channel, outcome.state, outcome.note)
            }
        }

        val result = outcome {
            when (group) {
                CampusHostGroup.JWXT -> {
                    if (CampusChannel.Timetable in targets || CampusChannel.Exams in targets) {
                        browser("jwxt.nwpu.edu.cn", desktop = true) {
                            if (CampusChannel.Timetable in targets) record(CampusChannel.Timetable, outcome {
                                val page = academic(NwpuLoginBrowser.COURSE_TABLE_URL) {
                                    NwpuWebVpnRouter.toDirect(it)?.substringBefore('?') == NwpuLoginBrowser.COURSE_TABLE_URL
                                }
                                check(NwpuAuthContextWaiter.awaitReady(view, page, timeoutMillis = 8_000))
                            })
                            if (CampusChannel.Exams in targets) record(CampusChannel.Exams, outcome {
                                val page = academic(NwpuExamWebExtractor.EXAM_URL, NwpuExamWebExtractor::isOfficialStudentPage)
                                check(NwpuExamWebExtractor.awaitReady(view, page))
                            })
                        }
                    }
                    if (CampusChannel.Classrooms in targets) check(classrooms().readCampuses().isNotEmpty())
                }
                CampusHostGroup.ECAMPUS -> browser("ecampus.nwpu.edu.cn") {
                    open(OfficialCardAccountRepository.PORTAL_URL, card::isPortalReady)
                    if (CampusChannel.Card in targets) record(CampusChannel.Card, outcome {
                        val account = card.cardAccount(view)
                        requireCurrent()
                        checkNotNull(display.saveCard(account))
                    })
                    if (CampusChannel.Network in targets) record(CampusChannel.Network, outcome {
                        val fee = card.networkFee(view)
                        if (fee.balance.isBlank()) throw CampusProbeFailure(CampusChannelState.SeparateLogin, "门户未返回余额，可打开网络自助服务核验")
                        val balance = CampusBalanceParser.networkFromPortal(fee, System.currentTimeMillis())
                        requireCurrent()
                        if (!life.store.saveNetworkIfCurrent(networkRevision, balance)) throw CampusProbeFailure(CampusChannelState.Deferred, "页面使用中，稍后重试")
                    })
                }
                CampusHostGroup.IC -> {
                    if (NwpuWebViewPool.cached("ic")?.isAttachedToWindow == true) throw CampusProbeFailure(CampusChannelState.Deferred, "页面使用中，稍后重试")
                    browser("ic.nwpu.edu.cn", desktop = true) {
                        open(OfficialIcSpaceRepository.ENTRY_URL, library::isReady)
                        if (view.title?.contains("资源访问提示") == true) open(OfficialIcSpaceRepository.WEBVPN_ENTRY_URL, library::isReady)
                        if (library.accNo(view) == null) {
                            open(library.casLoginUrl(view), library::isReady)
                            if (library.accNo(view) == null) verificationRequired()
                        }
                        val today = java.time.LocalDate.now(com.example.npucourse.domain.campus.IcSpaceJson.SCHOOL_ZONE)
                        library.myReservations(view, today, today.plusDays(7))
                    }
                }
                CampusHostGroup.BUS -> browser("hq-bus.nwpu.edu.cn") {
                    open(OfficialBusBookingRepository.ENTRY_URL, bus::isReady)
                    val student = await(3_000) { bus.studentNo(view) } ?: verificationRequired()
                    val rows = bus.myAppointments(view, student)
                    requireCurrent()
                    display.save(CampusDisplayStore.BUS, CampusListDisplay(emptyList(), rows.take(12).map {
                        "${it.routeName.take(40)} · ${it.departText.take(45)} · ${it.status.take(12)}"
                    }))
                }
                CampusHostGroup.ELECTRICITY -> {
                    val selection = life.store.selection ?: throw CampusProbeFailure(CampusChannelState.SelectDorm, "尚未绑定宿舍")
                    browser("yktapp.nwpu.edu.cn") {
                        open(OfficialCampusLifeRepository.ELECTRIC_PAGE) { NwpuWebVpnRouter.host(it) == "yktapp.nwpu.edu.cn" }
                        val balance = life.readElectricity(view, selection)
                        requireCurrent()
                        if (!life.store.saveElectricityIfCurrent(selection, balance)) throw CampusProbeFailure(CampusChannelState.SelectDorm, "尚未绑定宿舍")
                    }
                }
                CampusHostGroup.PARCELS -> withTimeout(18_000L) {
                    withContext(Dispatchers.IO) {
                        if (!cainiao.hasSession()) throw CampusProbeFailure(CampusChannelState.SeparateLogin, "未绑定淘宝/菜鸟账号")
                        // Persist the query into the unified parcel table so the parcel
                        // center, the Mine tab and the pickup widget all observe the same
                        // rows, instead of the probe discarding a read-only result.
                        parcelSync()
                    }
                }
            }
        }
        for (channel in remaining.toList()) {
            if (session == NwpuSession.events.value && revision == NwpuSession.accountChanges.value) record(channel, result)
            else report(channel, CampusChannelState.Deferred, "页面使用中，稍后重试")
        }
    }

    private suspend fun outcome(
        unavailable: CampusChannelState = CampusChannelState.Unavailable,
        action: suspend () -> Unit,
    ): CampusChannelOutcome = try {
        action()
        CampusChannelOutcome(CampusChannelState.Ready)
    } catch (cancelled: CancellationException) {
        currentCoroutineContext().ensureActive()
        CampusChannelOutcome(unavailable, "探测超时或连接中断，可切换直连/WebVPN或重试")
    } catch (failure: Exception) {
        val state = when (failure) {
            is CampusProbeFailure -> failure.state
            is OfficialBusBookingRepository.SessionRequiredException, is OfficialCardAccountRepository.SessionRequiredException,
            is OfficialClassroomWebTransport.VerificationRequired, is OfficialIcSpaceRepository.VerificationRequired,
            is OfficialCampusLifeRepository.VerificationRequired -> CampusChannelState.Verify
            is CainiaoAuthException -> CampusChannelState.SeparateLogin
            is CainiaoApiException -> if (failure.ret.any { "SESSION_EXPIRED" in it || "USER_VALIDATE" in it })
                CampusChannelState.SeparateLogin else unavailable
            else -> unavailable
        }
        val note = when (failure) {
            is CampusProbeFailure -> failure.note
            is CainiaoAuthException, is CainiaoApiException -> if (state == CampusChannelState.SeparateLogin) "淘宝登录已过期" else "菜鸟接口未能返回包裹"
            else -> failure.message?.takeIf { it.isNotBlank() }?.take(80)
        }
        CampusChannelOutcome(state, note)
    }

    private suspend fun CampusStatusBrowser.academic(entry: String, isPage: (String) -> Boolean): String {
        val page = open(entry) { isPage(it) || NwpuAuthPolicy.isJwxtSsoReturn(it) }
        return if (NwpuAuthPolicy.isJwxtSsoReturn(page)) open(entry, isPage) else page
    }

    private suspend fun <T> browser(
        host: String, desktop: Boolean = false, action: suspend CampusStatusBrowser.() -> T,
    ): T = CampusStatusBrowser(context, setOf(host), desktop).use { it.action() }

    private fun verificationRequired(): Nothing = throw CampusProbeFailure(CampusChannelState.Verify)

    companion object {
        private val authenticatedChannels = setOf(CampusChannel.Timetable, CampusChannel.Exams, CampusChannel.Card,
            CampusChannel.Network, CampusChannel.Rooms, CampusChannel.Seats, CampusChannel.Bus)
    }
}
