package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminSort
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResumeUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateUseCase
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(
    controllers = [
        BidNoticeBaseAmountManualCollectionInternalController::class,
        BidNoticeBaseAmountCollectionTargetAdminController::class,
        BidNoticeBaseAmountRecheckRunController::class,
    ],
)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=operations-token",
        "mate.internal-api.token-required=true",
    ],
)
class BidNoticeBaseAmountOperationsSecurityTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var pendingUseCase: BidNoticeBaseAmountManualCollectionPendingUseCase

    @MockitoBean
    private lateinit var claimUseCase: BidNoticeBaseAmountManualCollectionClaimUseCase

    @MockitoBean
    private lateinit var queryUseCase: BidNoticeBaseAmountCollectionTargetAdminQueryUseCase

    @MockitoBean
    private lateinit var resumeUseCase: BidNoticeBaseAmountCollectionTargetResumeUseCase

    @MockitoBean
    private lateinit var recheckRunUseCase: BidNoticeBaseAmountRecheckRunCreateUseCase

    @DisplayName("관리자와 internal 경로는 token이 없거나 틀리면 use case 전에 C004로 차단한다")
    @Test
    fun protectedPaths_missingOrInvalidToken_rejectBeforeUseCase() {
        mockMvc
            .perform(get("/api/v1/admin/nara/base-amount-collection-targets"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("C004"))
        mockMvc
            .perform(
                get("/internal/v1/nara/base-amount-collection-requests/pending")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer wrong-token"),
            ).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("C004"))
        mockMvc
            .perform(
                post("/internal/v1/nara/base-amount-recheck-runs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(recheckRunRequestJson()),
            ).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("C004"))

        verify(queryUseCase, never()).findTargets(anyTargetQuery())
        verify(pendingUseCase, never()).findPending(anyPendingQuery())
        verify(recheckRunUseCase, never()).create(anyRecheckRunCommand())
    }

    @DisplayName("올바른 Bearer token은 관리자와 internal 경로 모두 통과시킨다")
    @Test
    fun protectedPaths_validToken_reachesUseCases() {
        `when`(queryUseCase.findTargets(anyTargetQuery()))
            .thenReturn(BidNoticeBaseAmountCollectionTargetAdminPageResult(emptyList(), 0, 20, 0))
        `when`(pendingUseCase.findPending(anyPendingQuery()))
            .thenReturn(BidNoticeBaseAmountManualCollectionPendingResult(emptyList()))
        `when`(recheckRunUseCase.create(anyRecheckRunCommand()))
            .thenReturn(
                BidNoticeBaseAmountRecheckRunCreateResult(
                    collectionRunId = null,
                    collectionRunKey = "base-amount-recheck:security",
                    runStatus = null,
                    operationStatus = null,
                    targets = emptyList(),
                    duplicate = false,
                ),
            )

        mockMvc
            .perform(
                get("/api/v1/admin/nara/base-amount-collection-targets")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer operations-token"),
            ).andExpect(status().isOk)
        mockMvc
            .perform(
                get("/internal/v1/nara/base-amount-collection-requests/pending")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer operations-token"),
            ).andExpect(status().isOk)
        mockMvc
            .perform(
                get("/internal/v1/nara/bid-notices/base-amount-collection-targets")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer operations-token"),
            ).andExpect(status().isNotFound)
        mockMvc
            .perform(
                post("/internal/v1/nara/base-amount-recheck-runs")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer operations-token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(recheckRunRequestJson()),
            ).andExpect(status().isOk)

        verify(recheckRunUseCase).create(anyRecheckRunCommand())
    }

    @DisplayName("internal claim의 0 이하 ID는 C001이다")
    @Test
    fun claim_nonPositiveId_rejectsWithC001() {
        mockMvc
            .perform(
                post("/internal/v1/nara/base-amount-collection-requests/0/claim")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer operations-token"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verify(claimUseCase, never()).claim(anyClaimCommand())
    }

    @DisplayName("internal pending limit 경계 밖 값은 C001이다")
    @Test
    fun findPending_limitAboveMaximum_rejectsWithC001() {
        mockMvc
            .perform(
                get("/internal/v1/nara/base-amount-collection-requests/pending")
                    .param("limit", "101")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer operations-token"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verify(pendingUseCase, never()).findPending(anyPendingQuery())
    }

    private fun anyTargetQuery(): BidNoticeBaseAmountCollectionTargetAdminPageQuery =
        any(BidNoticeBaseAmountCollectionTargetAdminPageQuery::class.java)
            ?: BidNoticeBaseAmountCollectionTargetAdminPageQuery(
                technicalStatus = null,
                businessStatus = null,
                targetType = null,
                bidNoticeNo = null,
                keyword = null,
                lastFailureFrom = null,
                lastFailureTo = null,
                page = 0,
                size = 20,
                sort = BidNoticeBaseAmountCollectionTargetAdminSort.LAST_FAILURE_DESC,
            )

    private fun anyPendingQuery(): BidNoticeBaseAmountManualCollectionPendingQuery =
        any(BidNoticeBaseAmountManualCollectionPendingQuery::class.java)
            ?: BidNoticeBaseAmountManualCollectionPendingQuery(50)

    private fun anyRecheckRunCommand(): BidNoticeBaseAmountRecheckRunCreateCommand =
        any(BidNoticeBaseAmountRecheckRunCreateCommand::class.java)
            ?: BidNoticeBaseAmountRecheckRunCreateCommand(
                collectionRunKey = "placeholder",
                windowStart = java.time.OffsetDateTime.parse("2026-08-05T00:55:00Z"),
                windowEnd = java.time.OffsetDateTime.parse("2026-08-05T01:00:00Z"),
                limit = 100,
            )

    private fun recheckRunRequestJson() =
        """
        {
          "collectionRunKey": "base-amount-recheck:security",
          "windowStart": "2026-08-05T00:55:00Z",
          "windowEnd": "2026-08-05T01:00:00Z",
          "limit": 100
        }
        """.trimIndent()

    private fun anyClaimCommand(): BidNoticeBaseAmountManualCollectionClaimCommand =
        any(BidNoticeBaseAmountManualCollectionClaimCommand::class.java)
            ?: BidNoticeBaseAmountManualCollectionClaimCommand(1)
}
