package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionResult
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.time.OffsetDateTime

@WebMvcTest(BidNoticeBaseAmountSectionQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
class BidNoticeBaseAmountSectionQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeBaseAmountSectionQueryUseCase

    @Test
    fun `기초금액 endpoint는 optional 분류와 상태 및 공식 금액 타입을 보존한다`() {
        var captured: BidNoticeBaseAmountSectionQuery? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            result()
        }.`when`(useCase).get(BidNoticeBaseAmountSectionQuery(42L, "2"))

        mockMvc
            .perform(get("/api/v1/bid-notices/42/base-amounts").queryParam("bidClsfcNo", "2"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.bidNoticeId").value(42))
            .andExpect(jsonPath("$.data.scope").value("CLASSIFICATION"))
            .andExpect(jsonPath("$.data.requestedBidClsfcNo").value("2"))
            .andExpect(jsonPath("$.data.classificationCatalogAvailability").value("PROVIDED"))
            .andExpect(jsonPath("$.data.sectionCollectionState.freshness").value("STALE"))
            .andExpect(jsonPath("$.data.items[0].bidClsfcNo").value("2"))
            .andExpect(jsonPath("$.data.items[0].baseAmount").value(3322297.25))
            .andExpect(jsonPath("$.data.items[0].sourcePayloadId").doesNotExist())

        assertThat(captured).isEqualTo(BidNoticeBaseAmountSectionQuery(42L, "2"))
    }

    private fun result() =
        BidNoticeBaseAmountSectionResult(
            bidNoticeId = 42L,
            businessType = BidType.GOODS,
            scope = BidNoticeBaseAmountScope.CLASSIFICATION,
            requestedBidClsfcNo = "2",
            publicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            classificationCatalogAvailability = BidNoticeValueAvailability.PROVIDED,
            lastCompleteSnapshotAt = AT,
            sectionCollectionState =
                BidNoticeSectionCollectionState(
                    BidNoticeSectionCollectionStatus.FAILED,
                    BidNoticeSectionCollectionReasonCode.EXTERNAL_COLLECTION_FAILED,
                    BidNoticeSectionFreshness.STALE,
                    AT.plusMinutes(1),
                    AT,
                    AT,
                ),
            items =
                listOf(
                    BidNoticeBaseAmountSectionResult.Item(
                        bidClsfcNo = "2",
                        observedAt = AT.minusMinutes(1),
                        availability = BidNoticeValueAvailability.PROVIDED,
                        baseAmount = BigDecimal("3322297.25"),
                        evaluationBaseAmount = null,
                        pureConstructionCost = null,
                        availableAmount = null,
                        baseAmountOpenedAt = AT.minusMinutes(2),
                        sourceInputAt = AT.minusMinutes(2),
                        reservePriceRangeBeginRate = null,
                        reservePriceRangeEndRate = null,
                        difficultyCoefficient = null,
                        otherGeneralExpenseBaseRate = null,
                        generalManagementBaseRate = null,
                        profitBaseRate = null,
                        laborCostBaseRate = null,
                        environmentConservationCost = null,
                        subcontractPaymentGuaranteeFee = null,
                        remark1 = null,
                        remark2 = null,
                    ),
                ),
        )

    private companion object {
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-08-18T12:00:00+09:00")
    }
}
