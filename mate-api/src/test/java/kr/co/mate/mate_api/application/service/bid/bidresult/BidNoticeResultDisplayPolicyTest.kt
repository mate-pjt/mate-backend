package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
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

    @Test
    fun `현재 분류 확인 성공과 결과 0건은 명시적 미공개 상태다`() {
        val projection =
            BidNoticeResultDisplayPolicy.projectClassification(
                classificationFacts(successfulFacts(), success = true),
                hasResults = false,
            )

        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_PUBLISHED)
        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(projection.collectionState.reasonCode).isEqualTo(BidNoticeSectionCollectionReasonCode.CURRENT_RESULT_NOT_CONFIRMED)
        assertThat(projection.collectionState.freshness).isEqualTo(BidNoticeSectionFreshness.CURRENT)
    }

    @Test
    fun `분류 결과가 없고 부분 실패면 미평가와 partial 상태다`() {
        val facts =
            BidNoticeSectionCollectionFacts(
                requestExists = true,
                sourceJobStatus = NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                lastAttemptedAt = SUCCESSFUL_AT,
            )

        val projection = BidNoticeResultDisplayPolicy.projectClassification(classificationFacts(facts, failure = true), false)

        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_EVALUATED)
        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.PARTIALLY_FAILED)
    }

    @Test
    fun `현재 확인 성공과 raw failure 모순은 C006이다`() {
        assertThrows<MateException> {
            BidNoticeResultDisplayPolicy.projectClassification(
                classificationFacts(successfulFacts(), success = true, failure = true),
                false,
            )
        }
    }

    @Test
    fun `과거 결과가 있고 현재 요청이 없으면 결과 있음과 current 성공이다`() {
        val projection =
            BidNoticeResultDisplayPolicy.projectClassification(
                classificationFacts(
                    BidNoticeSectionCollectionFacts(requestExists = false, lastSuccessfulAt = SUCCESSFUL_AT),
                    success = true,
                ),
                hasResults = true,
            )

        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.RESULTS_AVAILABLE)
        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(projection.collectionState.freshness).isEqualTo(BidNoticeSectionFreshness.CURRENT)
    }

    @Test
    fun `과거 결과가 있고 현재 전체 실패면 결과 있음과 failed stale이다`() {
        val projection =
            BidNoticeResultDisplayPolicy.projectClassification(
                classificationFacts(
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        sourceJobStatus = NaraSourcePayloadJobStatus.FAILED,
                        lastSuccessfulAt = SUCCESSFUL_AT,
                    ),
                    success = true,
                    failure = true,
                ),
                hasResults = true,
            )

        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.RESULTS_AVAILABLE)
        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.FAILED)
        assertThat(projection.collectionState.freshness).isEqualTo(BidNoticeSectionFreshness.STALE)
    }

    @Test
    fun `요청하지 않은 빈 분류는 미평가 not requested no success이다`() {
        val projection =
            BidNoticeResultDisplayPolicy.projectClassification(
                classificationFacts(BidNoticeSectionCollectionFacts(requestExists = false)),
                hasResults = false,
            )

        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_EVALUATED)
        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.NOT_REQUESTED)
        assertThat(projection.collectionState.freshness).isEqualTo(BidNoticeSectionFreshness.NO_SUCCESS)
    }

    @ParameterizedTest
    @EnumSource(
        value = NaraSourcePayloadJobStatus::class,
        names = ["RECEIVED", "RETRY_WAIT"],
    )
    fun `빈 분류의 대기 중 수집은 pending이다`(sourceJobStatus: NaraSourcePayloadJobStatus) {
        val projection =
            BidNoticeResultDisplayPolicy.projectClassification(
                classificationFacts(BidNoticeSectionCollectionFacts(true, sourceJobStatus = sourceJobStatus)),
                hasResults = false,
            )

        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_EVALUATED)
        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.PENDING)
    }

    @Test
    fun `빈 분류의 진행 중 수집은 processing이다`() {
        val projection =
            BidNoticeResultDisplayPolicy.projectClassification(
                classificationFacts(
                    BidNoticeSectionCollectionFacts(true, sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSING),
                ),
                hasResults = false,
            )

        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_EVALUATED)
        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.PROCESSING)
    }

    @Test
    fun `결과 없는 현재 전체 실패는 미평가 failed no success이다`() {
        val projection =
            BidNoticeResultDisplayPolicy.projectClassification(
                classificationFacts(
                    BidNoticeSectionCollectionFacts(true, sourceJobStatus = NaraSourcePayloadJobStatus.FAILED),
                    failure = true,
                ),
                hasResults = false,
            )

        assertThat(projection.completeness).isEqualTo(BidNoticeResultSectionCompleteness.NOT_EVALUATED)
        assertThat(projection.collectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.FAILED)
        assertThat(projection.collectionState.freshness).isEqualTo(BidNoticeSectionFreshness.NO_SUCCESS)
    }

    private fun successfulFacts() =
        BidNoticeSectionCollectionFacts(
            requestExists = true,
            sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
            currentAttemptMatchesContent = true,
            lastSuccessfulAt = SUCCESSFUL_AT,
        )

    private fun classificationFacts(
        collectionFacts: BidNoticeSectionCollectionFacts,
        success: Boolean = false,
        failure: Boolean = false,
    ) = BidNoticeResultSectionReadModel.ClassificationFacts("1", success, success, failure, false, collectionFacts)

    private companion object {
        val SUCCESSFUL_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-01T10:00:00+09:00")
    }
}
