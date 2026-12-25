package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidNoticeStandingReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOutcomeReadModel
import kr.co.mate.mate_api.application.service.bid.analysis.BidderBidSample.standing
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.math.BigDecimal

class BidOpeningForecastQueryServiceTest {
    private val standings = mock(BidNoticeStandingReadPort::class.java)

    @Test
    fun `AI 투찰가를 한 곳 더 넣은 참여 수로 평균 대비 배율을 구한다`() {
        val standing = standing(rate = "100.5", openingRank = 2, combinationCount = 364, sameAmountCompanyCount = 2)
        `when`(standings.findForecastOutcome(7, 8)).thenReturn(ForecastOutcomeReadModel(BigDecimal("90450000"), standing, companyCount = 4))

        assertThat(service().getForecastOutcome(BidOpeningQuery(7, 8))).isEqualTo(
            BidAmountOutcomeResult(
                bidAmount = BigDecimal("90450000"),
                bidRate = BigDecimal("100.5000"),
                position = BidAmountPosition.ELIGIBLE,
                expectedRank = 2,
                belowMinimumOrder = null,
                combinationCount = 364,
                sameAmountCompanyCount = 2,
                firstPlaceProbability = BigDecimal("0.133333"),
                // 364 ÷ 1,365 ÷ 2곳 × 5곳
                averageMultiple = BigDecimal("0.67"),
            ),
        )
        assertThat(service().getForecastOutcome(BidOpeningQuery(7, 9))).isNull()
    }

    @Test
    fun `잘못된 ID는 입력 오류, 공개되지 않은 공고는 조회 대상 없음으로 답한다`() {
        assertThat(errorOf { service().getForecastOutcome(BidOpeningQuery(0, 8)) }).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(errorOf { service().getForecastOutcome(BidOpeningQuery(7, 0)) }).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(errorOf { service(isPublished = false).getForecastOutcome(BidOpeningQuery(7, 8)) })
            .isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    private fun errorOf(request: () -> Any?) = assertThrows<MateException> { request() }.errorCode

    private fun service(isPublished: Boolean = true) =
        BidOpeningForecastQueryService(standings, BidNoticeUserPublicationGuard { isPublished })
}
