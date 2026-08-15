package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.constructioncapability.BidNoticeConstructionCapabilityLimitQuery
import kr.co.mate.mate_api.application.port.input.bid.constructioncapability.BidNoticeConstructionCapabilityLimitQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.constructioncapability.BidNoticeConstructionCapabilityLimitResult
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimitMappingStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verifyNoInteractions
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

@WebMvcTest(BidNoticeConstructionCapabilityLimitQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
class BidNoticeConstructionCapabilityLimitQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeConstructionCapabilityLimitQueryUseCase

    @Test
    @DisplayName("인증 없이 공개 제한을 반환하며 내부 provenance와 raw entry는 노출하지 않는다")
    fun get_populated_returnsPublicFieldsOnly() {
        doReturn(result()).`when`(useCase).get(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/42/construction-capability-limits"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.bidNoticeId").value(42))
            .andExpect(jsonPath("$.data.limits[0].groupNo").value(1))
            .andExpect(jsonPath("$.data.limits[0].sequenceNo").value(2))
            .andExpect(jsonPath("$.data.limits[0].rawIndustryName").value("토공사업"))
            .andExpect(jsonPath("$.data.limits[0].rawIndustryCode").value("0045"))
            .andExpect(jsonPath("$.data.limits[0].requiredAmountKrw").value(1_500_000_000L))
            .andExpect(jsonPath("$.data.limits[0].mappingStatus").value("OFFICIAL_SUCCESSOR"))
            .andExpect(jsonPath("$.data.limits[0].matchedIndustry.code").value("4989"))
            .andExpect(jsonPath("$.data.limits[0].displaySubcategoryName").value("토공사"))
            .andExpect(jsonPath("$.data.limits[0].rawEntry").doesNotExist())
            .andExpect(jsonPath("$.data.limits[0].sourcePayloadId").doesNotExist())
            .andExpect(jsonPath("$.data.limits[0].sourceNoticeItemIndex").doesNotExist())
            .andExpect(jsonPath("$.data.limits[0].industryReferenceMappingId").doesNotExist())
    }

    @Test
    @DisplayName("활성 공고에 제한이 없으면 200 빈 목록을 반환한다")
    fun get_empty_returnsEmptyList() {
        doReturn(BidNoticeConstructionCapabilityLimitResult(42L, emptyList()))
            .`when`(useCase)
            .get(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/42/construction-capability-limits"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.limits").isEmpty)
    }

    @Test
    @DisplayName("없는 또는 삭제된 공고는 공개 API에서 404로 축약한다")
    fun get_missing_returnsNotFound() {
        doThrow(MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다."))
            .`when`(useCase)
            .get(anyQuery())

        mockMvc
            .perform(get("/api/v1/bid-notices/404/construction-capability-limits"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("C003"))
    }

    @Test
    @DisplayName("공고 ID가 0이면 binding 경계에서 400이며 use case를 호출하지 않는다")
    fun get_nonPositiveId_returnsBadRequest() {
        mockMvc
            .perform(get("/api/v1/bid-notices/0/construction-capability-limits"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    private fun result() =
        BidNoticeConstructionCapabilityLimitResult(
            bidNoticeId = 42L,
            limits =
                listOf(
                    BidNoticeConstructionCapabilityLimitResult.Item(
                        groupNo = 1,
                        sequenceNo = 2,
                        rawIndustryName = "토공사업",
                        rawIndustryCode = "0045",
                        requiredAmountKrw = BigDecimal("1500000000"),
                        mappingStatus = BidNoticeConstructionCapabilityLimitMappingStatus.OFFICIAL_SUCCESSOR,
                        matchedIndustry = BidNoticeConstructionCapabilityLimitResult.MatchedIndustry(10L, "4989", "지반조성ㆍ포장공사업"),
                        displaySubcategoryName = "토공사",
                    ),
                ),
        )

    private fun anyQuery(): BidNoticeConstructionCapabilityLimitQuery =
        any(BidNoticeConstructionCapabilityLimitQuery::class.java) ?: BidNoticeConstructionCapabilityLimitQuery(1L)
}
