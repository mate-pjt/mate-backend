package kr.co.mate.mate_api.domain.bid.entity.enums

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class BidNoticeEnrichmentTypeTest {
    @Test
    @DisplayName("공고 보강 데이터 종류는 면허제한, 참가가능지역, 기초금액을 포함한다")
    fun entries_containsSupportedEnrichmentTypes() {
        assertThat(BidNoticeEnrichmentType.entries)
            .containsExactly(
                BidNoticeEnrichmentType.LICENSE_LIMIT,
                BidNoticeEnrichmentType.PARTICIPATION_REGION,
                BidNoticeEnrichmentType.BASE_AMOUNT,
            )
    }
}
