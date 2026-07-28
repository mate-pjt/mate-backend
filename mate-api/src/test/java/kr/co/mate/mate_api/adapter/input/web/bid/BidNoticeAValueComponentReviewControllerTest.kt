package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentRejectCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentInclusionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReviewStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime

@WebMvcTest(BidNoticeAValueComponentReviewController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class BidNoticeAValueComponentReviewControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var reviewUseCase: BidNoticeAValueComponentReviewUseCase

    @MockitoBean
    private lateinit var reprocessUseCase: BidNoticeAValueComponentReprocessUseCase

    @Test
    @DisplayName("검토 상태 query를 사용하는 승인 계약 경로로 검토 대상을 조회한다")
    fun getReviewTargets_approvedContractPath_returnsTargets() {
        doAnswer { listOf(reviewResult()) }.`when`(reviewUseCase).getReviewTargets(25)

        mockMvc
            .perform(
                get("/internal/v1/nara/a-value-component-definitions")
                    .queryParam("reviewStatus", "NEEDS_REVIEW")
                    .queryParam("limit", "25"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].definitionId").value(41))
            .andExpect(jsonPath("$.data[0].reviewStatus").value("NEEDS_REVIEW"))
    }

    @Test
    @DisplayName("approval 경로는 적용 종료일을 포함한 승인 명령으로 변환한다")
    fun approve_approvedContractPath_mapsEffectiveTo() {
        var captured: BidNoticeAValueComponentApproveCommand? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            reviewResult(BidNoticeAValueComponentReviewStatus.APPROVED)
        }.`when`(reviewUseCase).approve(anyApproveCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/a-value-component-definitions/41/approval")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {
                          "componentCode": "NEW_COST",
                          "componentName": "신규 비용",
                          "inclusionMode": "ALWAYS_WHEN_A_APPLIES",
                          "sourceFlagField": null,
                          "effectiveFrom": "2026-07-01T00:00:00+09:00",
                          "effectiveTo": "2026-12-31T00:00:00+09:00",
                          "officialSource": "조달청 공식 문서",
                          "officialVersion": "2026-07",
                          "approvedBy": "mate-admin"
                        }
                        """.trimIndent(),
                    ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.reviewStatus").value("APPROVED"))

        assertThat(captured?.definitionId).isEqualTo(41L)
        assertThat(captured?.effectiveTo).isEqualTo(OffsetDateTime.parse("2026-12-31T00:00:00+09:00"))
    }

    @Test
    @DisplayName("rejection 경로는 정의 ID를 거절 명령으로 전달한다")
    fun reject_approvedContractPath_mapsDefinitionId() {
        var captured: BidNoticeAValueComponentRejectCommand? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            reviewResult(BidNoticeAValueComponentReviewStatus.REJECTED)
        }.`when`(reviewUseCase).reject(anyRejectCommand())

        mockMvc
            .perform(post("/internal/v1/nara/a-value-component-definitions/41/rejection"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.reviewStatus").value("REJECTED"))

        assertThat(captured).isEqualTo(BidNoticeAValueComponentRejectCommand(41L))
    }

    private fun anyApproveCommand(): BidNoticeAValueComponentApproveCommand =
        any(BidNoticeAValueComponentApproveCommand::class.java)
            ?: BidNoticeAValueComponentApproveCommand(
                definitionId = 0,
                componentCode = "PLACEHOLDER",
                componentName = "placeholder",
                inclusionMode = BidNoticeAValueComponentInclusionMode.ALWAYS_WHEN_A_APPLIES,
                sourceFlagField = null,
                effectiveFrom = CURRENT_AT,
                effectiveTo = null,
                officialSource = "placeholder",
                officialVersion = null,
                approvedBy = "placeholder",
            )

    private fun anyRejectCommand(): BidNoticeAValueComponentRejectCommand =
        any(BidNoticeAValueComponentRejectCommand::class.java) ?: BidNoticeAValueComponentRejectCommand(0)

    private fun reviewResult(
        status: BidNoticeAValueComponentReviewStatus = BidNoticeAValueComponentReviewStatus.NEEDS_REVIEW,
    ): BidNoticeAValueComponentReviewResult =
        BidNoticeAValueComponentReviewResult(
            definitionId = 41,
            componentCode = if (status == BidNoticeAValueComponentReviewStatus.APPROVED) "NEW_COST" else null,
            sourceAmountField = "newCost",
            componentName = if (status == BidNoticeAValueComponentReviewStatus.APPROVED) "신규 비용" else null,
            reviewStatus = status,
            inclusionMode =
                if (status == BidNoticeAValueComponentReviewStatus.APPROVED) {
                    BidNoticeAValueComponentInclusionMode.ALWAYS_WHEN_A_APPLIES
                } else {
                    null
                },
            sourceFlagField = null,
            effectiveFrom = if (status == BidNoticeAValueComponentReviewStatus.APPROVED) CURRENT_AT else null,
            effectiveTo = null,
            firstSeenAt = CURRENT_AT.minusDays(1),
            reprocessRequestId = if (status == BidNoticeAValueComponentReviewStatus.APPROVED) 51 else null,
            duplicate = false,
        )

    private companion object {
        private val CURRENT_AT = OffsetDateTime.parse("2026-07-01T00:00:00+09:00")
    }
}
