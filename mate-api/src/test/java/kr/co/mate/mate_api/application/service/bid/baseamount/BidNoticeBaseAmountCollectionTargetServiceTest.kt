package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.query.BidNoticeBaseAmountCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class BidNoticeBaseAmountCollectionTargetServiceTest {
    private val readQueries = mutableListOf<BidNoticeBaseAmountCollectionTargetReadQuery>()
    private lateinit var readResult: BidNoticeBaseAmountCollectionTargetReadResult
    private val targetPort =
        BidNoticeBaseAmountCollectionTargetPort { query ->
            readQueries += query
            readResult
        }
    private val clock = Clock.fixed(Instant.parse("2026-07-26T01:00:00Z"), ZoneOffset.UTC)
    private val service = BidNoticeBaseAmountCollectionTargetService(targetPort, clock)

    @BeforeEach
    fun setUp() {
        readQueries.clear()
        readResult = BidNoticeBaseAmountCollectionTargetReadResult(emptyList(), 0)
    }

    @Test
    @DisplayName("대상 조회는 requestKey 없이 재확인 식별 정보만 반환한다")
    fun getTargets_returnsTargetIdentifiersWithoutRequestKey() {
        readResult =
            BidNoticeBaseAmountCollectionTargetReadResult(
                items =
                    listOf(
                        target(
                            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                            nextCheckAt = OffsetDateTime.parse("2026-07-26T10:10:00+09:00"),
                        ),
                    ),
                missingBidEndDateCount = 0,
            )

        val first = service.getTargets(BidNoticeBaseAmountCollectionTargetQuery(limit = 100))
        val second = service.getTargets(BidNoticeBaseAmountCollectionTargetQuery(limit = 100))

        assertThat(first.items.single().bidNoticeId).isEqualTo(41L)
        assertThat(first.items.single().nextCheckAt).isEqualTo(second.items.single().nextCheckAt)
    }

    @Test
    @DisplayName("BASE_AMOUNT와 A_VALUE 대상은 각 대상 유형을 그대로 반환한다")
    fun getTargets_differentTargetTypes_returnsEachType() {
        readResult =
            BidNoticeBaseAmountCollectionTargetReadResult(
                items =
                    listOf(
                        target(BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT),
                        target(BidNoticeBaseAmountCollectionTargetType.A_VALUE),
                    ),
                missingBidEndDateCount = 0,
            )

        val result = service.getTargets(BidNoticeBaseAmountCollectionTargetQuery(limit = 2))

        assertThat(result.items.map { it.targetType })
            .containsExactly(
                BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                BidNoticeBaseAmountCollectionTargetType.A_VALUE,
            )
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 0, 1001, 2147483647])
    @DisplayName("limit이 허용 범위를 벗어나면 DB를 조회하지 않고 입력 오류로 거부한다")
    fun getTargets_invalidLimit_rejectsBeforePortCall(limit: Int) {
        assertThatThrownBy {
            service.getTargets(BidNoticeBaseAmountCollectionTargetQuery(limit))
        }.isInstanceOf(kr.co.mate.mate_api.global.exception.MateException::class.java)

        assertThat(readQueries).isEmpty()
    }

    @Test
    @DisplayName("조회 포트에는 주입된 현재 시각과 요청 limit을 그대로 전달한다")
    fun getTargets_validQuery_passesFixedCurrentTimeAndLimit() {
        service.getTargets(BidNoticeBaseAmountCollectionTargetQuery(limit = 37))

        assertThat(readQueries).containsExactly(
            BidNoticeBaseAmountCollectionTargetReadQuery(
                currentAt = OffsetDateTime.parse("2026-07-26T01:00:00Z"),
                limit = 37,
            ),
        )
    }

    private fun target(
        targetType: BidNoticeBaseAmountCollectionTargetType,
        nextCheckAt: OffsetDateTime = OffsetDateTime.parse("2026-07-26T10:10:00+09:00"),
    ): BidNoticeBaseAmountCollectionTargetReadModel =
        BidNoticeBaseAmountCollectionTargetReadModel(
            bidNoticeId = 41,
            bidNtceNo = "R26BK000001",
            bidNtceOrd = "000",
            bidEndDate = OffsetDateTime.parse("2026-07-30T10:00:00+09:00"),
            nextCheckAt = nextCheckAt,
            targetType = targetType,
        )
}
