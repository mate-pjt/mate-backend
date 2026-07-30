package kr.co.mate.mate_api.adapter.input.web.bid.request

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminSort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.function.Consumer

class BidNoticeBaseAmountAdminQueryRequestsTest {
    @DisplayName("대상 조회 조건은 공백을 제거하고 허용된 업무 상태와 정렬을 변환한다")
    @Test
    fun targetRequest_validValues_normalizesQuery() {
        val query =
            BidNoticeBaseAmountCollectionTargetAdminPageRequest(
                targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                businessStatus = " PUBLISHED ",
                bidNoticeNo = " R26BK001 ",
                keyword = " 공사 ",
                page = 2,
                size = 40,
                sort = "bidNoticeId,asc",
            ).toQuery()

        assertThat(query.businessStatus).isEqualTo("PUBLISHED")
        assertThat(query.bidNoticeNo).isEqualTo("R26BK001")
        assertThat(query.keyword).isEqualTo("공사")
        assertThat(query.offset).isEqualTo(80)
        assertThat(query.sort).isEqualTo(BidNoticeBaseAmountCollectionTargetAdminSort.BID_NOTICE_ID_ASC)
    }

    @DisplayName("대상 유형과 맞지 않는 업무 상태는 C001이다")
    @Test
    fun targetRequest_mismatchedBusinessStatus_rejectsWithC001() {
        assertC001 {
            BidNoticeBaseAmountCollectionTargetAdminPageRequest(
                targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                businessStatus = "WAITING_BASE_AMOUNT",
            ).toQuery()
        }
    }

    @DisplayName("역전된 기간, 잘못된 정렬, page-size 곱 overflow는 모두 C001이다")
    @Test
    fun queryRequest_invalidBoundaries_rejectWithC001() {
        val from = OffsetDateTime.parse("2026-07-29T11:00:00+09:00")
        val to = from.minusSeconds(1)

        assertC001 {
            BidNoticeBaseAmountManualCollectionAdminPageRequest(
                requestedFrom = from,
                requestedTo = to,
            ).toQuery()
        }
        assertC001 {
            BidNoticeBaseAmountCollectionTargetAdminPageRequest(sort = "unknown,desc").toQuery()
        }
        assertC001 {
            BidNoticeBaseAmountManualCollectionAdminPageRequest(
                page = Int.MAX_VALUE,
                size = 100,
            ).toQuery()
        }
    }

    private fun assertC001(block: () -> Unit) {
        assertThatThrownBy(block)
            .isInstanceOf(MateException::class.java)
            .satisfies(
                Consumer { exception ->
                    assertThat((exception as MateException).errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                },
            )
    }
}
