package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount.AdminBidNoticeBaseAmountSummaryFacts
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class AdminBidNoticeBaseAmountSummaryProjectorTest {
    private val projector = AdminBidNoticeBaseAmountSummaryProjector()

    @Test
    fun `다중 분류 값은 count와 range를 보존하고 단일 대표값을 만들지 않는다`() {
        val result =
            projector.project(
                AdminBidNoticeBaseAmountSummaryFacts(
                    bidNoticeId = 1L,
                    bidType = BidType.GOODS,
                    knownClassificationCount = 3,
                    providedValueCount = 2,
                    minBaseAmount = 100L.toBigDecimal(),
                    maxBaseAmount = 1_000L.toBigDecimal(),
                    lastCompleteSnapshotAt = AT,
                    lastCompleteSourcePayloadId = 10L,
                ),
            )

        assertThat(result.scope).isEqualTo(BidNoticeBaseAmountScope.CLASSIFICATION)
        assertThat(result.knownClassificationCount).isEqualTo(3)
        assertThat(result.providedValueCount).isEqualTo(2)
        assertThat(result.minBaseAmount).isEqualTo(100L.toBigDecimal())
        assertThat(result.maxBaseAmount).isEqualTo(1_000L.toBigDecimal())
        assertThat(result.singleBaseAmount).isNull()
        assertThat(result.classificationCatalogAvailability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
    }

    @Test
    fun `공사 단일 값은 NOTICE 값으로 표시하고 분류 catalog를 적용하지 않는다`() {
        val result =
            projector.project(
                facts(
                    bidType = BidType.CONSTRUCTION,
                    knownClassificationCount = 0,
                    providedValueCount = 1,
                    minBaseAmount = 100L,
                    maxBaseAmount = 100L,
                ),
            )

        assertThat(result.scope).isEqualTo(BidNoticeBaseAmountScope.NOTICE)
        assertThat(result.singleBaseAmount).isEqualTo(100L.toBigDecimal())
        assertThat(result.classificationCatalogAvailability).isEqualTo(BidNoticeValueAvailability.NOT_APPLICABLE)
    }

    @Test
    fun `summary count와 금액 범위 불변식 위반은 C006이다`() {
        val invalidFacts =
            listOf(
                facts(BidType.CONSTRUCTION, 1, 0, null, null),
                facts(BidType.GOODS, 0, 0, 100L, 100L),
                facts(BidType.GOODS, 1, 1, null, 100L),
                facts(BidType.GOODS, 1, 1, 100L, 200L),
            )

        invalidFacts.forEach { facts ->
            assertThatThrownBy { projector.project(facts) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                }
        }
    }

    private fun facts(
        bidType: BidType,
        knownClassificationCount: Int,
        providedValueCount: Int,
        minBaseAmount: Long?,
        maxBaseAmount: Long?,
    ) = AdminBidNoticeBaseAmountSummaryFacts(
        bidNoticeId = 1L,
        bidType = bidType,
        knownClassificationCount = knownClassificationCount,
        providedValueCount = providedValueCount,
        minBaseAmount = minBaseAmount?.toBigDecimal(),
        maxBaseAmount = maxBaseAmount?.toBigDecimal(),
        lastCompleteSnapshotAt = AT,
        lastCompleteSourcePayloadId = 10L,
    )

    private companion object {
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-08-18T12:00:00+09:00")
    }
}
