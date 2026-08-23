package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class BidNoticeSectionCollectionPolicyTest {
    @Test
    fun `skipped와 aborted는 FAILED 안에서 안정 reason으로 구분한다`() {
        val skipped =
            BidNoticeSectionCollectionPolicy.project(
                BidNoticeSectionCollectionFacts(true, operationStatus = NaraCollectionRunOperationStatus.SKIPPED),
            )
        val aborted =
            BidNoticeSectionCollectionPolicy.project(
                BidNoticeSectionCollectionFacts(true, operationStatus = NaraCollectionRunOperationStatus.ABORTED),
            )

        assertThat(skipped.status).isEqualTo(BidNoticeSectionCollectionStatus.FAILED)
        assertThat(skipped.reasonCode).isEqualTo(BidNoticeSectionCollectionReasonCode.UPSTREAM_SKIPPED)
        assertThat(aborted.reasonCode).isEqualTo(BidNoticeSectionCollectionReasonCode.COLLECTION_ABORTED)
    }

    @Test
    fun `이전 성공 projection과 최신 실패는 stale로 판정한다`() {
        val successfulAt = OffsetDateTime.parse("2026-08-01T10:00:00+09:00")
        val state =
            BidNoticeSectionCollectionPolicy.project(
                BidNoticeSectionCollectionFacts(
                    requestExists = true,
                    sourceJobStatus = NaraSourcePayloadJobStatus.FAILED,
                    lastSuccessfulAt = successfulAt,
                ),
            )

        assertThat(state.status).isEqualTo(BidNoticeSectionCollectionStatus.FAILED)
        assertThat(state.freshness).isEqualTo(BidNoticeSectionFreshness.STALE)
    }

    @Test
    fun `현재 enrichment 성공은 content 상태와 run 일치로 확정한다`() {
        val processedAt = OffsetDateTime.parse("2026-08-01T10:00:00+09:00")
        val state =
            BidNoticeSectionCollectionPolicy.projectEnrichment(
                BidNoticeSectionCollectionFacts(
                    requestExists = true,
                    operationStatus = NaraCollectionRunOperationStatus.COMPLETED,
                    sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
                    contentStatus = BidNoticeEnrichmentStatus.NO_ROWS,
                    currentAttemptMatchesContent = true,
                    lastSuccessfulAt = processedAt,
                ),
            )

        assertThat(state.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(state.freshness).isEqualTo(BidNoticeSectionFreshness.CURRENT)
    }

    @Test
    fun `전체 operation이 대기 또는 처리 중이면 source job의 선행 완료를 중간 상태로 본다`() {
        val cases =
            listOf(
                Triple(
                    NaraCollectionRunOperationStatus.PENDING,
                    BidNoticeSectionCollectionStatus.PENDING,
                    BidNoticeSectionCollectionReasonCode.WAITING_FOR_SOURCE,
                ),
                Triple(
                    NaraCollectionRunOperationStatus.RUNNING,
                    BidNoticeSectionCollectionStatus.PROCESSING,
                    BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING,
                ),
            )

        cases.forEach { (operationStatus, expectedStatus, expectedReason) ->
            val state =
                BidNoticeSectionCollectionPolicy.projectEnrichment(
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        operationStatus = operationStatus,
                        sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
                    ),
                )

            assertThat(state.status).isEqualTo(expectedStatus)
            assertThat(state.reasonCode).isEqualTo(expectedReason)
        }
    }

    @Test
    fun `source Job 상태는 대기 재시도 처리 부분실패 실패를 서로 다른 공개 상태로 보존한다`() {
        val cases =
            listOf(
                Triple(
                    NaraSourcePayloadJobStatus.RECEIVED,
                    BidNoticeSectionCollectionStatus.PENDING,
                    BidNoticeSectionCollectionReasonCode.WAITING_FOR_SOURCE,
                ),
                Triple(
                    NaraSourcePayloadJobStatus.RETRY_WAIT,
                    BidNoticeSectionCollectionStatus.PENDING,
                    BidNoticeSectionCollectionReasonCode.WAITING_FOR_RETRY,
                ),
                Triple(
                    NaraSourcePayloadJobStatus.PROCESSING,
                    BidNoticeSectionCollectionStatus.PROCESSING,
                    BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING,
                ),
                Triple(
                    NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                    BidNoticeSectionCollectionStatus.PARTIALLY_FAILED,
                    BidNoticeSectionCollectionReasonCode.ITEM_PROCESSING_PARTIALLY_FAILED,
                ),
                Triple(
                    NaraSourcePayloadJobStatus.FAILED,
                    BidNoticeSectionCollectionStatus.FAILED,
                    BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING_FAILED,
                ),
            )

        cases.forEach { (jobStatus, expectedStatus, expectedReason) ->
            val state =
                BidNoticeSectionCollectionPolicy.project(
                    BidNoticeSectionCollectionFacts(requestExists = true, sourceJobStatus = jobStatus),
                )

            assertThat(state.status).isEqualTo(expectedStatus)
            assertThat(state.reasonCode).isEqualTo(expectedReason)
            assertThat(state.freshness).isEqualTo(BidNoticeSectionFreshness.NO_SUCCESS)
        }
    }

    @Test
    fun `외부 수집 실패는 성공처럼 보이는 하위 상태보다 우선한다`() {
        val state =
            BidNoticeSectionCollectionPolicy.project(
                BidNoticeSectionCollectionFacts(
                    requestExists = true,
                    sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
                    contentStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
                    currentAttemptHasExternalFailure = true,
                    currentAttemptMatchesContent = true,
                ),
            )

        assertThat(state.status).isEqualTo(BidNoticeSectionCollectionStatus.FAILED)
        assertThat(state.reasonCode).isEqualTo(BidNoticeSectionCollectionReasonCode.EXTERNAL_COLLECTION_FAILED)
    }

    @Test
    fun `완료된 enrichment가 content를 증명하지 못하면 부분실패와 freshness를 반환한다`() {
        val successfulAt = OffsetDateTime.parse("2026-08-01T10:00:00+09:00")
        val state =
            BidNoticeSectionCollectionPolicy.projectEnrichment(
                BidNoticeSectionCollectionFacts(
                    requestExists = true,
                    operationStatus = NaraCollectionRunOperationStatus.COMPLETED,
                    sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
                    contentStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
                    currentAttemptMatchesContent = false,
                    lastSuccessfulAt = successfulAt,
                ),
            )

        assertThat(state.status).isEqualTo(BidNoticeSectionCollectionStatus.PARTIALLY_FAILED)
        assertThat(state.reasonCode).isEqualTo(BidNoticeSectionCollectionReasonCode.CURRENT_RESULT_NOT_CONFIRMED)
        assertThat(state.freshness).isEqualTo(BidNoticeSectionFreshness.STALE)
    }

    @Test
    fun `완료로 판단된 enrichment의 content 누락과 현재 UNKNOWN 연결은 C006이다`() {
        assertThatThrownBy {
            BidNoticeSectionCollectionPolicy.projectEnrichment(
                BidNoticeSectionCollectionFacts(
                    requestExists = true,
                    operationStatus = NaraCollectionRunOperationStatus.COMPLETED,
                    contentStatus = null,
                ),
            )
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }

        assertThatThrownBy {
            BidNoticeSectionCollectionPolicy.projectEnrichment(
                BidNoticeSectionCollectionFacts(
                    requestExists = true,
                    sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
                    contentStatus = null,
                ),
            )
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }

        assertThatThrownBy {
            BidNoticeSectionCollectionPolicy.projectEnrichment(
                BidNoticeSectionCollectionFacts(
                    requestExists = true,
                    contentStatus = BidNoticeEnrichmentStatus.UNKNOWN,
                    currentAttemptMatchesContent = true,
                ),
            )
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    fun `요청 이력이 없는 legacy content는 성공과 실패를 보존한다`() {
        val succeeded =
            BidNoticeSectionCollectionPolicy.projectEnrichment(
                BidNoticeSectionCollectionFacts(false, contentStatus = BidNoticeEnrichmentStatus.NO_ROWS),
            )
        val failed =
            BidNoticeSectionCollectionPolicy.projectEnrichment(
                BidNoticeSectionCollectionFacts(false, contentStatus = BidNoticeEnrichmentStatus.FETCH_FAILED),
            )

        assertThat(succeeded.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(succeeded.freshness).isEqualTo(BidNoticeSectionFreshness.CURRENT)
        assertThat(failed.status).isEqualTo(BidNoticeSectionCollectionStatus.FAILED)
        assertThat(failed.reasonCode).isEqualTo(BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING_FAILED)
    }
}
