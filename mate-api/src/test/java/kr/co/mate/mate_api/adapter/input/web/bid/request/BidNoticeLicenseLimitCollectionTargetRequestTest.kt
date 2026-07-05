package kr.co.mate.mate_api.adapter.input.web.bid.request

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetQuery
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.CollectionTargetMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.LocalDate

class BidNoticeLicenseLimitCollectionTargetRequestTest {
    @Test
    @DisplayName("query parameter를 생략하면 RECENT 공사 대상 조회 기본값을 사용한다")
    fun toQuery_defaultValues() {
        val query = BidNoticeLicenseLimitCollectionTargetRequest().toQuery()

        assertThat(query.mode).isEqualTo(CollectionTargetMode.RECENT)
        assertThat(query.bidType).isEqualTo(BidType.CONSTRUCTION)
        assertThat(query.fromBidNoticeDate).isNull()
        assertThat(query.toBidNoticeDate).isNull()
        assertThat(query.onlyOpen).isTrue()
        assertThat(query.includeFailed).isFalse()
        assertThat(query.limit).isEqualTo(BidNoticeLicenseLimitCollectionTargetQuery.DEFAULT_LIMIT)
    }

    @Test
    @DisplayName("businessType은 한글 설명과 enum 이름을 모두 내부 BidType으로 변환한다")
    fun toQuery_businessTypeMapping() {
        assertThat(BidNoticeLicenseLimitCollectionTargetRequest(businessType = "용역").toQuery().bidType)
            .isEqualTo(BidType.SERVICE)
        assertThat(BidNoticeLicenseLimitCollectionTargetRequest(businessType = "GOODS").toQuery().bidType)
            .isEqualTo(BidType.GOODS)
        assertThat(BidNoticeLicenseLimitCollectionTargetRequest(businessType = "   ").toQuery().bidType)
            .isNull()
    }

    @Test
    @DisplayName("RECENT 외 모드는 onlyOpen을 생략하면 false로 정리한다")
    fun toQuery_nonRecentDefaultOnlyOpenFalse() {
        val query = BidNoticeLicenseLimitCollectionTargetRequest(mode = CollectionTargetMode.BACKFILL).toQuery()

        assertThat(query.onlyOpen).isFalse()
    }

    @Test
    @DisplayName("지원하지 않는 businessType은 입력 오류로 거부한다")
    fun toQuery_invalidBusinessType() {
        assertThatThrownBy {
            BidNoticeLicenseLimitCollectionTargetRequest(businessType = "기타").toQuery()
        }.isInstanceOf(MateException::class.java)
            .hasMessageContaining("지원하지 않는 businessType입니다.")
    }

    @Test
    @DisplayName("공고일 시작일이 종료일보다 늦으면 입력 오류로 거부한다")
    fun toQuery_invalidDateRange() {
        assertThatThrownBy {
            BidNoticeLicenseLimitCollectionTargetRequest(
                fromBidNoticeDate = LocalDate.of(2026, 7, 31),
                toBidNoticeDate = LocalDate.of(2026, 7, 1),
            ).toQuery()
        }.isInstanceOf(MateException::class.java)
            .hasMessageContaining("fromBidNoticeDate는 toBidNoticeDate보다 늦을 수 없습니다.")
    }

    @Test
    @DisplayName("limit 범위를 벗어나면 입력 오류로 거부한다")
    fun toQuery_invalidLimit() {
        assertThatThrownBy {
            BidNoticeLicenseLimitCollectionTargetRequest(limit = 0).toQuery()
        }.isInstanceOf(MateException::class.java)
            .hasMessageContaining("limit은 1 이상")
    }
}
