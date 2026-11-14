package com.example.npucourse.data.auth

import android.content.Context
import android.net.Uri
import com.example.npucourse.data.cainiao.CainiaoApiException
import com.example.npucourse.data.cainiao.CainiaoAuthException
import com.example.npucourse.data.cainiao.CainiaoRepository
import com.example.npucourse.data.repository.OfficialBusBookingRepository
import com.example.npucourse.data.repository.OfficialCampusLifeRepository
import com.example.npucourse.data.repository.OfficialCardAccountRepository
import com.example.npucourse.data.repository.OfficialClassroomRepository
import com.example.npucourse.data.repository.OfficialClassroomWebTransport
import com.example.npucourse.data.repository.OfficialIcSpaceRepository
import com.example.npucourse.domain.auth.NwpuAuthContextWaiter
import com.example.npucourse.domain.auth.NwpuAuthPolicy
import com.example.npucourse.domain.campus.CampusChannel
import com.example.npucourse.domain.campus.CampusChannelState
import com.example.npucourse.domain.importer.NwpuExamWebExtractor
import com.example.npucourse.domain.importer.NwpuLoginBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only a coarse outcome leaves these read-only checks. No balance, ID or records are published. */
internal class CampusStatusChecks(private val context: Context) {
    private val bus = OfficialBusBookingRepository()
    private val card = OfficialCardAccountRepository()
    private val library = OfficialIcSpaceRepository()
    private val life = OfficialCampusLifeRepository(context)
    private val cainiao by lazy { CainiaoRepository(context) }

    suspend fun check(channel: CampusChannel): CampusChannelState = withContext(Dispatchers.Main.immediate) {
        try {
            when (channel) {
                CampusChannel.Timetable -> academic(NwpuLoginBrowser.COURSE_TABLE_URL) {
                    NwpuAuthContextWaiter.awaitReady(view, view.url.orEmpty(), timeoutMillis = 8_000)
                }
                CampusChannel.Exams -> academic(NwpuExamWebExtractor.EXAM_URL, NwpuExamWebExtractor::isOfficialStudentPage) {
                    NwpuExamWebExtractor.awaitReady(view, view.url.orEmpty())
                }
                CampusChannel.Classrooms -> OfficialClassroomRepository(context).use { check(it.readCampuses().isNotEmpty()) }
                CampusChannel.Bus -> browser("hq-bus.nwpu.edu.cn") {
                    open(OfficialBusBookingRepository.ENTRY_URL, bus::isReady)
                    val student = await(3_000) { bus.studentNo(view) } ?: verificationRequired()
                    bus.myAppointments(view, student)
                }
                CampusChannel.Rooms, CampusChannel.Seats -> library(channel)
                CampusChannel.Card -> browser("ecampus.nwpu.edu.cn") {
                    open(OfficialCardAccountRepository.PORTAL_URL, card::isPortalReady)
                    val account = card.cardAccount(view)
                    check(account.balance.isNotBlank())
                }
                CampusChannel.Electricity -> {
                    val selection = life.store.selection ?: return@withContext CampusChannelState.SelectDorm
                    browser("yktapp.nwpu.edu.cn") {
                        open(OfficialCampusLifeRepository.ELECTRIC_PAGE) { Uri.parse(it).host == "yktapp.nwpu.edu.cn" }
                        life.readElectricity(view, selection)
                    }
                    if (life.store.selection != selection) return@withContext CampusChannelState.SelectDorm
                }
                CampusChannel.Network -> browser("zizhu.nwpu.edu.cn") {
                    val url = open(OfficialCampusLifeRepository.NETWORK_PAGE) { Uri.parse(it).host == "zizhu.nwpu.edu.cn" }
                    if (NwpuAuthPolicy.isNetworkPasswordPage(url)) throw CampusProbeFailure(CampusChannelState.SeparateLogin)
                    checkNotNull(await(4_000) { life.readNetworkBalance(view) })
                }
                CampusChannel.Parcels -> {
                    if (!cainiao.hasSession()) return@withContext CampusChannelState.SeparateLogin
                    cainiao.parcels()
                }
            }
            CampusChannelState.Ready
        } catch (failure: CampusProbeFailure) {
            failure.state
        } catch (_: OfficialBusBookingRepository.SessionRequiredException) {
            CampusChannelState.Verify
        } catch (_: OfficialCardAccountRepository.SessionRequiredException) {
            CampusChannelState.Verify
        } catch (_: OfficialClassroomWebTransport.VerificationRequired) {
            CampusChannelState.Verify
        } catch (_: OfficialIcSpaceRepository.VerificationRequired) {
            CampusChannelState.Verify
        } catch (_: OfficialCampusLifeRepository.VerificationRequired) {
            CampusChannelState.Verify
        } catch (_: CainiaoAuthException) {
            CampusChannelState.SeparateLogin
        } catch (failure: CainiaoApiException) {
            if (failure.ret.any { "SESSION_EXPIRED" in it || "USER_VALIDATE" in it }) CampusChannelState.SeparateLogin
            else CampusChannelState.Unavailable
        }
    }

    private suspend fun academic(
        entry: String,
        isPage: (String) -> Boolean = { it.substringBefore('?') == entry },
        ready: suspend CampusStatusBrowser.() -> Boolean,
    ) = browser("jwxt.nwpu.edu.cn", desktop = true) {
        val page = open(entry) { isPage(it) || NwpuAuthPolicy.isJwxtSsoReturn(it) }
        if (NwpuAuthPolicy.isJwxtSsoReturn(page)) open(entry, isPage)
        check(ready())
    }

    private suspend fun library(channel: CampusChannel) = browser(
        "ic.nwpu.edu.cn", "https-ic-nwpu-edu-cn-443.webvpn.nwpu.edu.cn", desktop = true,
    ) {
        open(OfficialIcSpaceRepository.ENTRY_URL, library::isReady)
        if (view.title?.contains("资源访问提示") == true) {
            open(OfficialIcSpaceRepository.WEBVPN_ENTRY_URL, library::isReady)
        }
        if (await(2_500) { library.accNo(view) } == null) {
            val login = library.casLoginUrl(view)
            open(login, library::isReady)
            await(3_000) { library.accNo(view) } ?: verificationRequired()
        }
        if (channel == CampusChannel.Rooms) library.categories(view) else library.seatAreas(view)
    }

    private suspend fun <T> browser(
        vararg hosts: String,
        desktop: Boolean = false,
        action: suspend CampusStatusBrowser.() -> T,
    ): T = CampusStatusBrowser(context, hosts.toSet(), desktop).use { it.action() }

    private fun verificationRequired(): Nothing = throw CampusProbeFailure(CampusChannelState.Verify)
}
