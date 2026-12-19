package kr.co.mate.mate_api.adapter.input.web.bidnoticealert

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertCategoryCountsResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertItemResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertReleaseResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertReleaseScope
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertStatusQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertStatusResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertUseCase
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ChangeAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ReleaseAccountBidNoticeAlertsCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(AccountBidNoticeAlertController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
    AccountBidNoticeAlertNoStoreFilter::class,
)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=operations-token",
        "mate.internal-api.token-required=true",
        "mate.auth.http.frontend-origin=https://app.mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://app.mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=true",
    ],
)
class AccountBidNoticeAlertControllerTest {
    @Autowired private lateinit var mockMvc: MockMvc

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean private lateinit var useCase: AccountBidNoticeAlertUseCase

    @Test
    fun `write and status endpoints use only the principal account and return no-store`() {
        authenticate()
        doAnswer { AccountBidNoticeAlertStatusResult(BID_NOTICE_ID, true, NOW) }
            .`when`(useCase)
            .activate(anyChangeCommand())
        doAnswer { AccountBidNoticeAlertStatusResult(BID_NOTICE_ID, false, null) }
            .`when`(useCase)
            .deactivate(anyChangeCommand())
        doAnswer { AccountBidNoticeAlertStatusResult(BID_NOTICE_ID, false, null) }
            .`when`(useCase)
            .getStatus(anyStatusQuery())

        mockMvc
            .perform(put("/api/v1/me/bid-notice-alerts/$BID_NOTICE_ID").authorized())
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.active").value(true))
            .andExpect(jsonPath("$.data.registeredAt").value("2026-08-31T10:00:00+09:00"))
        mockMvc
            .perform(delete("/api/v1/me/bid-notice-alerts/$BID_NOTICE_ID").authorized())
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.active").value(false))
            .andExpect(jsonPath("$.data.registeredAt").value(nullValue()))
        mockMvc
            .perform(get("/api/v1/me/bid-notice-alerts/$BID_NOTICE_ID").authorized())
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.active").value(false))
            .andExpect(jsonPath("$.data.registeredAt").value(nullValue()))

        val changeCaptor = ArgumentCaptor.forClass(ChangeAccountBidNoticeAlertCommand::class.java)
        verify(useCase).activate(changeCaptor.capture() ?: changeCommandPlaceholder())
        assertThat(changeCaptor.value).isEqualTo(ChangeAccountBidNoticeAlertCommand(PRINCIPAL.accountId, BID_NOTICE_ID))
        verify(useCase).deactivate(changeCaptor.capture() ?: changeCommandPlaceholder())
        assertThat(changeCaptor.value).isEqualTo(ChangeAccountBidNoticeAlertCommand(PRINCIPAL.accountId, BID_NOTICE_ID))
        val statusCaptor = ArgumentCaptor.forClass(AccountBidNoticeAlertStatusQuery::class.java)
        verify(useCase).getStatus(statusCaptor.capture() ?: statusQueryPlaceholder())
        assertThat(statusCaptor.value).isEqualTo(AccountBidNoticeAlertStatusQuery(PRINCIPAL.accountId, BID_NOTICE_ID))
    }

    @Test
    fun `managed list ignores client accountId and exposes category counts`() {
        authenticate()
        doAnswer { pageResult() }.`when`(useCase).getPage(anyPageQuery())

        mockMvc
            .perform(
                get("/api/v1/me/bid-notice-alerts")
                    .authorized()
                    .queryParam("category", "RESULT_COMPLETED")
                    .queryParam("page", "0")
                    .queryParam("size", "20")
                    .queryParam("accountId", "999999"),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.category").value("RESULT_COMPLETED"))
            .andExpect(jsonPath("$.data.content[0].bidNoticeId").value(BID_NOTICE_ID))
            .andExpect(jsonPath("$.data.counts.total").value(4))
            .andExpect(jsonPath("$.data.counts.resultCompleted").value(1))

        val captor = ArgumentCaptor.forClass(AccountBidNoticeAlertPageQuery::class.java)
        verify(useCase).getPage(captor.capture() ?: pageQueryPlaceholder())
        assertThat(captor.value)
            .isEqualTo(AccountBidNoticeAlertPageQuery(PRINCIPAL.accountId, AccountBidNoticeAlertCategory.RESULT_COMPLETED, 0, 20))
    }

    @Test
    fun `취소 분류로 목록을 조회하면 취소 공고와 전체 취소 건수를 반환한다`() {
        authenticate()
        val category = AccountBidNoticeAlertCategory.CANCELLED
        val page = pageResult()
        val item =
            page.content.single().copy(
                noticeName = "취소 공고",
                status = BidNoticeStatus.CANCELLED,
                progressState = BidNoticeProgressState.CANCELLED,
                category = category,
            )
        doAnswer { page.copy(category = category, content = listOf(item)) }
            .`when`(useCase)
            .getPage(AccountBidNoticeAlertPageQuery(PRINCIPAL.accountId, category, 0, 20))

        mockMvc
            .perform(get("/api/v1/me/bid-notice-alerts").authorized().queryParam("category", "CANCELLED"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.category").value("CANCELLED"))
            .andExpect(jsonPath("$.data.content[0].category").value("CANCELLED"))
            .andExpect(jsonPath("$.data.counts.cancelled").value(1))
    }

    @Test
    fun `managed list without category requests every category and returns item categories`() {
        authenticate()
        doAnswer { pageResult().copy(category = null) }.`when`(useCase).getPage(anyPageQuery())

        mockMvc
            .perform(get("/api/v1/me/bid-notice-alerts").authorized())
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.category").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.data.content[0].category").value("RESULT_COMPLETED"))
            .andExpect(jsonPath("$.data.counts.total").value(4))

        val captor = ArgumentCaptor.forClass(AccountBidNoticeAlertPageQuery::class.java)
        verify(useCase).getPage(captor.capture() ?: pageQueryPlaceholder())
        assertThat(captor.value).isEqualTo(AccountBidNoticeAlertPageQuery(PRINCIPAL.accountId, null, 0, 20))
    }

    @Test
    fun `only activate returns not found while status and deactivate converge unavailable notice to inactive`() {
        authenticate()
        doAnswer { throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND) }
            .`when`(useCase)
            .activate(anyChangeCommand())
        doAnswer { AccountBidNoticeAlertStatusResult(BID_NOTICE_ID, false, null) }
            .`when`(useCase)
            .deactivate(anyChangeCommand())
        doAnswer { AccountBidNoticeAlertStatusResult(BID_NOTICE_ID, false, null) }
            .`when`(useCase)
            .getStatus(anyStatusQuery())

        mockMvc
            .perform(put("/api/v1/me/bid-notice-alerts/$BID_NOTICE_ID").authorized())
            .andExpect(status().isNotFound)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.code").value(GlobalErrorCode.RESOURCE_NOT_FOUND.code))
        mockMvc
            .perform(delete("/api/v1/me/bid-notice-alerts/$BID_NOTICE_ID").authorized())
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.active").value(false))
        mockMvc
            .perform(get("/api/v1/me/bid-notice-alerts/$BID_NOTICE_ID").authorized())
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.active").value(false))
    }

    @Test
    fun `release binds only the principal account and returns counts as no-store JSON`() {
        authenticate()
        doAnswer { AccountBidNoticeAlertReleaseResult(2, AccountBidNoticeAlertCategoryCountsResult(3, 1, 1, 0, 0, 1)) }
            .`when`(useCase)
            .release(anyReleaseCommand())

        mockMvc
            .perform(
                post("/api/v1/me/bid-notice-alert-releases")
                    .authorized()
                    .queryParam("accountId", "999999")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"scope":"SELECTED","bidNoticeIds":[77,78,77]}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.releasedCount").value(2))
            .andExpect(jsonPath("$.data.counts.total").value(3))
            .andExpect(jsonPath("$.data.counts.resultCompleted").value(0))
            .andExpect(jsonPath("$.data.counts.cancelled").value(1))
        mockMvc
            .perform(
                post("/api/v1/me/bid-notice-alert-releases")
                    .authorized()
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"scope":"ALL"}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))

        val captor = ArgumentCaptor.forClass(ReleaseAccountBidNoticeAlertsCommand::class.java)
        verify(useCase, times(2)).release(captor.capture() ?: releaseCommandPlaceholder())
        assertThat(captor.allValues).containsExactly(
            ReleaseAccountBidNoticeAlertsCommand(PRINCIPAL.accountId, AccountBidNoticeAlertReleaseScope.SELECTED, listOf(77L, 78L)),
            ReleaseAccountBidNoticeAlertsCommand(PRINCIPAL.accountId, AccountBidNoticeAlertReleaseScope.ALL),
        )
    }

    @Test
    fun `invalid release body returns no-store bad request without calling the use case`() {
        authenticate()

        mockMvc
            .perform(
                post("/api/v1/me/bid-notice-alert-releases")
                    .authorized()
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"scope":"ALL","accountId":999999}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))
        verify(useCase, never()).release(anyReleaseCommand())
    }

    @Test
    fun `unauthenticated release returns no-store with unauthorized`() {
        mockMvc
            .perform(post("/api/v1/me/bid-notice-alert-releases").contentType(MediaType.APPLICATION_JSON).content("""{"scope":"ALL"}"""))
            .andExpect(status().isUnauthorized)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
    }

    @Test
    fun `unauthenticated request returns no-store with unauthorized`() {
        mockMvc
            .perform(get("/api/v1/me/bid-notice-alerts/$BID_NOTICE_ID"))
            .andExpect(status().isUnauthorized)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
    }

    @Test
    fun `invalid category returns no-store with bad request`() {
        authenticate()

        mockMvc
            .perform(get("/api/v1/me/bid-notice-alerts").authorized().queryParam("category", "UNKNOWN"))
            .andExpect(status().isBadRequest)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
    }

    @Test
    fun `page and size bounds return no-store with bad request`() {
        authenticate()

        mockMvc
            .perform(
                get("/api/v1/me/bid-notice-alerts")
                    .authorized()
                    .queryParam("category", "GENERAL")
                    .queryParam("page", "-1"),
            ).andExpect(status().isBadRequest)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        mockMvc
            .perform(
                get("/api/v1/me/bid-notice-alerts")
                    .authorized()
                    .queryParam("category", "GENERAL")
                    .queryParam("size", "101"),
            ).andExpect(status().isBadRequest)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
    }

    @Test
    fun `non-positive bid notice id returns no-store with bad request`() {
        authenticate()

        mockMvc
            .perform(put("/api/v1/me/bid-notice-alerts/0").authorized())
            .andExpect(status().isBadRequest)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
    }

    @Test
    fun `malformed path id returns no-store with bad request`() {
        authenticate()

        mockMvc
            .perform(get("/api/v1/me/bid-notice-alerts/not-a-number").authorized())
            .andExpect(status().isBadRequest)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
    }

    private fun pageResult() =
        AccountBidNoticeAlertPageResult(
            content =
                listOf(
                    AccountBidNoticeAlertItemResult(
                        BID_NOTICE_ID,
                        "20260831001",
                        "00",
                        "개찰 완료 공고",
                        BidNoticeStatus.NORMAL,
                        BidNoticeProgressState.RESULT_AVAILABLE,
                        AccountBidNoticeAlertCategory.RESULT_COMPLETED,
                        NOW.minusDays(2),
                        NOW.minusDays(1),
                        NOW.minusHours(12),
                        NOW.minusDays(3),
                    ),
                ),
            category = AccountBidNoticeAlertCategory.RESULT_COMPLETED,
            page = 0,
            size = 20,
            totalElements = 1,
            counts = AccountBidNoticeAlertCategoryCountsResult(4, 1, 0, 1, 1, 1),
        )

    private fun authenticate() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder.authorized() =
        header(HttpHeaders.AUTHORIZATION, "Bearer token")

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyChangeCommand(): ChangeAccountBidNoticeAlertCommand {
        any<ChangeAccountBidNoticeAlertCommand>()
        return ChangeAccountBidNoticeAlertCommand(1, 1)
    }

    private fun anyStatusQuery(): AccountBidNoticeAlertStatusQuery {
        any<AccountBidNoticeAlertStatusQuery>()
        return AccountBidNoticeAlertStatusQuery(1, 1)
    }

    private fun anyPageQuery(): AccountBidNoticeAlertPageQuery {
        any<AccountBidNoticeAlertPageQuery>()
        return pageQueryPlaceholder()
    }

    private fun anyReleaseCommand(): ReleaseAccountBidNoticeAlertsCommand {
        any<ReleaseAccountBidNoticeAlertsCommand>()
        return releaseCommandPlaceholder()
    }

    private fun releaseCommandPlaceholder() = ReleaseAccountBidNoticeAlertsCommand(1, AccountBidNoticeAlertReleaseScope.ALL)

    private fun changeCommandPlaceholder() = ChangeAccountBidNoticeAlertCommand(1, 1)

    private fun statusQueryPlaceholder() = AccountBidNoticeAlertStatusQuery(1, 1)

    private fun pageQueryPlaceholder() = AccountBidNoticeAlertPageQuery(1, AccountBidNoticeAlertCategory.GENERAL, 0, 20)

    private companion object {
        const val BID_NOTICE_ID = 77L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-31T10:00:00+09:00")
        val PRINCIPAL = AccountPrincipal(15L, UUID.fromString("00000000-0000-0000-0000-000000000175"))
    }
}
