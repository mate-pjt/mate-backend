package kr.co.mate.mate_api.domain.bid.entity

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class BidNoticeParticipationRegionTest {
    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("BidNotice와 Region으로 참여 가능 지역을 생성한다")
        @Test
        fun withBidNoticeAndRegion_success() {
            val bidNotice = createBidNotice()
            val region = Region(code = "11", name = "서울특별시", depth = 1)

            val participationRegion =
                BidNoticeParticipationRegion(
                    bidNotice = bidNotice,
                    region = region,
                )

            assertThat(participationRegion.bidNotice).isEqualTo(bidNotice)
            assertThat(participationRegion.region).isEqualTo(region)
            assertThat(participationRegion.id).isNull()
        }
    }

    private fun createBidNotice(): BidNotice =
        BidNotice(
            bidNtceNo = "202605190001",
            bidNtceOrd = "00",
            noticeName = "테스트 공고",
        )
}
