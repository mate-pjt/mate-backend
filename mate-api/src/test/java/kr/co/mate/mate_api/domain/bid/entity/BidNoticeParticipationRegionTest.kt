package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class BidNoticeParticipationRegionTest {
    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("원문 지역명과 매핑된 Region으로 참가가능지역을 생성한다")
        @Test
        fun withBidNoticeIdAndRegionId_success() {
            val participationRegion =
                BidNoticeParticipationRegion(
                    bidNoticeId = 1L,
                    rawRegionName = "서울특별시",
                    regionId = 10L,
                    normalizedRegionName = "서울특별시",
                    mappingStatus = BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT,
                )

            assertThat(participationRegion.bidNoticeId).isEqualTo(1L)
            assertThat(participationRegion.rawRegionName).isEqualTo("서울특별시")
            assertThat(participationRegion.regionId).isEqualTo(10L)
            assertThat(participationRegion.normalizedRegionName).isEqualTo("서울특별시")
            assertThat(participationRegion.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_EXACT)
        }

        @DisplayName("지역 마스터와 매핑하지 못해도 원문 지역명을 보존한다")
        @Test
        fun unmatchedRegion_preservesRawRegionName() {
            val participationRegion =
                BidNoticeParticipationRegion(
                    bidNoticeId = 1L,
                    rawRegionName = "공고서 참조",
                )

            assertThat(participationRegion.bidNoticeId).isEqualTo(1L)
            assertThat(participationRegion.rawRegionName).isEqualTo("공고서 참조")
            assertThat(participationRegion.regionId).isNull()
            assertThat(participationRegion.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.UNMATCHED)
        }
    }
}
