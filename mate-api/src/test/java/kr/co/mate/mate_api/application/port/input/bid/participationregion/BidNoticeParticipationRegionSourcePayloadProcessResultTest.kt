package kr.co.mate.mate_api.application.port.input.bid.participationregion

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class BidNoticeParticipationRegionSourcePayloadProcessResultTest {
    @Test
    @DisplayName("처리 대상이 없으면 skipped 결과의 상태는 null이다")
    fun skipped_withoutStatus_returnsUnprocessedResultWithNullStatus() {
        val result = BidNoticeParticipationRegionSourcePayloadProcessResult.skipped(sourcePayloadId = 101L)

        assertThat(result.sourcePayloadId).isEqualTo(101L)
        assertThat(result.processed).isFalse()
        assertThat(result.status).isNull()
    }

    @Test
    @DisplayName("이미 처리된 저장 데이터는 skipped 결과에 기존 상태를 보존한다")
    fun skipped_withStatus_preservesExistingStatus() {
        val result =
            BidNoticeParticipationRegionSourcePayloadProcessResult.skipped(
                sourcePayloadId = 102L,
                status = BidNoticeParticipationRegionSourcePayloadStatus.PROCESSED,
            )

        assertThat(result.sourcePayloadId).isEqualTo(102L)
        assertThat(result.processed).isFalse()
        assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.PROCESSED)
    }
}
