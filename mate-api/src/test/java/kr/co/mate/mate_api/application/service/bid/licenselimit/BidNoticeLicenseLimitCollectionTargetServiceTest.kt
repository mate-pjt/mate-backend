package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionReason
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetQuery
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.CollectionTargetMode
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.query.BidNoticeLicenseLimitCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadModel
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadReason
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import java.time.LocalDate
import java.time.OffsetDateTime

class BidNoticeLicenseLimitCollectionTargetServiceTest {
    private val targetPort: BidNoticeLicenseLimitCollectionTargetPort = mock()
    private val service = BidNoticeLicenseLimitCollectionTargetService(targetPort)

    @Test
    @DisplayName("조회 조건을 persistence read query로 넘기고 결과를 application result로 변환한다")
    fun getTargets_mapsQueryAndResult() {
        val query =
            BidNoticeLicenseLimitCollectionTargetQuery(
                mode = CollectionTargetMode.BACKFILL,
                bidType = BidType.CONSTRUCTION,
                fromBidNoticeDate = LocalDate.of(2026, 7, 1),
                toBidNoticeDate = LocalDate.of(2026, 7, 31),
                onlyOpen = false,
                includeFailed = true,
                limit = 500,
            )
        var capturedQuery: BidNoticeLicenseLimitCollectionTargetReadQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            BidNoticeLicenseLimitCollectionTargetReadResult(
                items =
                    listOf(
                        readModel(
                            reason = BidNoticeLicenseLimitCollectionTargetReadReason.LICENSE_LIMIT_FAILED,
                        ),
                    ),
                totalCandidateCount = 12,
            )
        }.`when`(targetPort).findTargets(anyReadQuery())

        val result = service.getTargets(query)

        verify(targetPort).findTargets(anyReadQuery())
        assertThat(capturedQuery).isEqualTo(query.toExpectedReadQuery())
        assertThat(result.totalCandidateCount).isEqualTo(12)
        assertThat(result.items.single().bidNtceNo).isEqualTo("R25BK00937461")
        assertThat(result.items.single().collectionReason).isEqualTo(BidNoticeLicenseLimitCollectionReason.LICENSE_LIMIT_FAILED)
    }

    private fun readModel(reason: BidNoticeLicenseLimitCollectionTargetReadReason): BidNoticeLicenseLimitCollectionTargetReadModel =
        BidNoticeLicenseLimitCollectionTargetReadModel(
            bidNoticeId = 10,
            bidNtceNo = "R25BK00937461",
            bidNtceOrd = "000",
            businessType = "공사",
            bidNoticeName = "문성고등학교 비탈면공사 수의계약 안내공고",
            bidNoticeDate = OffsetDateTime.parse("2026-07-01T10:00:00+09:00"),
            bidCloseDate = OffsetDateTime.parse("2026-07-10T10:00:00+09:00"),
            collectionReason = reason,
        )

    private fun BidNoticeLicenseLimitCollectionTargetQuery.toExpectedReadQuery(): BidNoticeLicenseLimitCollectionTargetReadQuery =
        BidNoticeLicenseLimitCollectionTargetReadQuery(
            mode = mode,
            bidType = bidType,
            fromBidNoticeDate = fromBidNoticeDate,
            toBidNoticeDate = toBidNoticeDate,
            onlyOpen = onlyOpen,
            includeFailed = includeFailed,
            limit = limit,
        )

    private fun anyReadQuery(): BidNoticeLicenseLimitCollectionTargetReadQuery =
        any(BidNoticeLicenseLimitCollectionTargetReadQuery::class.java) ?: readQueryPlaceholder()

    private fun readQueryPlaceholder(): BidNoticeLicenseLimitCollectionTargetReadQuery =
        BidNoticeLicenseLimitCollectionTargetReadQuery(
            mode = CollectionTargetMode.RECENT,
            bidType = BidType.CONSTRUCTION,
            fromBidNoticeDate = null,
            toBidNoticeDate = null,
            onlyOpen = true,
            includeFailed = false,
            limit = BidNoticeLicenseLimitCollectionTargetQuery.DEFAULT_LIMIT,
        )
}
