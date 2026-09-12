package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeInitialASelection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeInitialASelectionFact
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeInitialASelectionPolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class NaraRangeInitialASelectionPolicyTest {
    private val normal =
        NaraRangeInitialASelectionFact(
            1,
            NaraSourcePayloadJobStatus.PROCESSED,
            false,
            true,
            BidNoticeAValueAcquisitionStatus.PUBLISHED,
        )

    @Test fun `A waits for BASE worker terminal not merely raw delivery`() {
        for (status in listOf(
            null,
            NaraSourcePayloadJobStatus.RECEIVED,
            NaraSourcePayloadJobStatus.PROCESSING,
            NaraSourcePayloadJobStatus.RETRY_WAIT,
        )) {
            assertThat(NaraRangeInitialASelectionPolicy.select(listOf(normal.copy(baseJobStatus = status)))).isNull()
        }
    }

    @Test fun `unknown and failed observations are blocked rather than normal excluded`() {
        val result =
            requireNotNull(
                NaraRangeInitialASelectionPolicy.select(
                    listOf(
                        normal,
                        normal.copy(noticeId = 2, applicable = false, acquisitionStatus = BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE),
                        normal.copy(
                            noticeId = 3,
                            applicable = null,
                            acquisitionStatus = BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN,
                        ),
                        normal.copy(noticeId = 4, baseJobStatus = NaraSourcePayloadJobStatus.FAILED),
                        normal.copy(noticeId = 5, baseJobStatus = null, baseExternalFailure = true),
                    ),
                ),
            )
        assertThat(result.selectedNoticeIds).containsExactly(1)
        assertThat(result.blockedCount).isEqualTo(3)
    }

    @Test fun `zero selected and no selected marker are different concepts`() {
        assertThat(NaraRangeInitialASelectionPolicy.select(emptyList())).isEqualTo(NaraRangeInitialASelection(emptySet(), 0))
        val unknown = normal.copy(acquisitionStatus = null)
        assertThat(NaraRangeInitialASelectionPolicy.select(listOf(unknown))).isEqualTo(NaraRangeInitialASelection(emptySet(), 1))
    }
}
