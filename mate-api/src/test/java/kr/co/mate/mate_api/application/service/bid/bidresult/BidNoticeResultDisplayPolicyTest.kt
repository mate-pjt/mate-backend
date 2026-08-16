package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class BidNoticeResultDisplayPolicyTest {
    @Test
    fun `수집 요청 전 빈 결과는 미공개로 추측하지 않는다`() {
        val projection =
            BidNoticeResultDisplayPolicy.project(
                BidNoticeSectionCollectionFacts(requestExists = false),
                hasResults = false,
            )

        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.NOT_REQUESTED)
        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_EVALUATED)
    }

    @Test
    fun `수집 성공이 증명된 빈 결과만 결과 미공개로 판정한다`() {
        val projection =
            BidNoticeResultDisplayPolicy.project(
                BidNoticeSectionCollectionFacts(
                    requestExists = true,
                    sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
                    currentAttemptMatchesContent = true,
                    lastSuccessfulAt = SUCCESSFUL_AT,
                ),
                hasResults = false,
            )

        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(projection.collectionState.freshness).isEqualTo(BidNoticeSectionFreshness.CURRENT)
        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_PUBLISHED)
    }

    @Test
    fun `이전 결과를 유지한 최신 수집 실패는 결과와 stale 상태를 함께 반환한다`() {
        val projection =
            BidNoticeResultDisplayPolicy.project(
                BidNoticeSectionCollectionFacts(
                    requestExists = true,
                    sourceJobStatus = NaraSourcePayloadJobStatus.FAILED,
                    lastSuccessfulAt = SUCCESSFUL_AT,
                ),
                hasResults = true,
            )

        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.FAILED)
        assertThat(projection.collectionState.freshness).isEqualTo(BidNoticeSectionFreshness.STALE)
        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.RESULTS_AVAILABLE)
    }

    private companion object {
        val SUCCESSFUL_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-01T10:00:00+09:00")
    }
}
