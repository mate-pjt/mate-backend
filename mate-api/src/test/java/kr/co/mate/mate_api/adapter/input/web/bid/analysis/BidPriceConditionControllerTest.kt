package kr.co.mate.mate_api.adapter.input.web.bid.analysis

import kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAuthorizationConfigurer
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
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

@WebMvcTest(BidPriceConditionController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
class BidPriceConditionControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidPriceConditionQueryUseCase

    @Test
    fun `로그인하지 않아도 계산에 넣을 값을 볼 수 있고 모르는 값은 null로 나온다`() {
        `when`(useCase.getConditions(7)).thenReturn(
            BidPriceConditionResult(
                businessType = BidType.CONSTRUCTION,
                baseAmount = BigDecimal("656260000"),
                estimatedPrice = 596_600_000,
                lowerLimitRate = BigDecimal("89.745"),
                aValue = null,
                pureConstructionCost = BigDecimal("548051654"),
                reservePriceRangeBeginRate = BigDecimal("-2.5"),
                reservePriceRangeEndRate = BigDecimal("2.5"),
            ),
        )
        `when`(useCase.getConditions(8)).thenThrow(MateException(GlobalErrorCode.RESOURCE_NOT_FOUND))

        mockMvc
            .perform(get("/api/v1/bid-notices/7/bid-price-conditions"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.businessType").value("CONSTRUCTION"))
            .andExpect(jsonPath("$.data.baseAmount").value(656_260_000))
            .andExpect(jsonPath("$.data.estimatedPrice").value(596_600_000))
            .andExpect(jsonPath("$.data.lowerLimitRate").value(89.745))
            .andExpect(jsonPath("$.data.aValue").value(nullValue()))
            .andExpect(jsonPath("$.data.pureConstructionCost").value(548_051_654))
            .andExpect(jsonPath("$.data.reservePriceRangeBeginRate").value(-2.5))
            .andExpect(jsonPath("$.data.reservePriceRangeEndRate").value(2.5))
        mockMvc.perform(get("/api/v1/bid-notices/8/bid-price-conditions")).andExpect(status().isNotFound)
    }
}
