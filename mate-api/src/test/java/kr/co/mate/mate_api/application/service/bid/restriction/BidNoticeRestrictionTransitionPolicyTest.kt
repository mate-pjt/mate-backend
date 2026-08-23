package kr.co.mate.mate_api.application.service.bid.restriction

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class BidNoticeRestrictionTransitionPolicyTest {
    private val policy = BidNoticeRestrictionTransitionPolicy()

    @Test
    fun `정상 행은 식별된 실패와 전체 실패보다 우선하고 나머지 공고만 실패한다`() {
        val decisions =
            policy.decide(
                BidNoticeRestrictionCompletionEvidence(
                    runNoticeIds = setOf(1, 2, 3),
                    confirmedHasRowsNoticeIds = setOf(1),
                    identifiedFailureNoticeIds = setOf(1, 2),
                    hasUnidentifiedFailure = true,
                ),
            )

        assertThat(decisions).containsExactly(
            BidNoticeRestrictionTransition(
                bidNoticeId = 1,
                currentAttemptStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
                publication =
                    BidNoticeRestrictionPublication.Publish(
                        outcome = BidNoticeEnrichmentStatus.HAS_ROWS,
                    ),
            ),
            BidNoticeRestrictionTransition(
                bidNoticeId = 2,
                currentAttemptStatus = BidNoticeEnrichmentStatus.FETCH_FAILED,
                publication = BidNoticeRestrictionPublication.Preserve(publishedState = null),
            ),
            BidNoticeRestrictionTransition(
                bidNoticeId = 3,
                currentAttemptStatus = BidNoticeEnrichmentStatus.FETCH_FAILED,
                publication = BidNoticeRestrictionPublication.Preserve(publishedState = null),
            ),
        )
        assertThat(decisions.drop(1).map { it.publication.isRestricted }).containsExactly(false, false)
    }

    @Test
    fun `실패는 마지막 공식 성공 상태와 확정 boolean을 보존한다`() {
        val decisions =
            policy.decide(
                BidNoticeRestrictionCompletionEvidence(
                    runNoticeIds = setOf(10, 20),
                    confirmedHasRowsNoticeIds = emptySet(),
                    identifiedFailureNoticeIds = setOf(10, 20),
                    hasUnidentifiedFailure = false,
                    publishedStates =
                        mapOf(
                            10L to
                                BidNoticeRestrictionPublishedState(
                                    outcome = BidNoticeEnrichmentStatus.HAS_ROWS,
                                    isRestricted = true,
                                ),
                            20L to
                                BidNoticeRestrictionPublishedState(
                                    outcome = BidNoticeEnrichmentStatus.NO_ROWS,
                                    isRestricted = false,
                                ),
                        ),
                ),
            )

        assertThat(decisions.map(BidNoticeRestrictionTransition::publication)).containsExactly(
            BidNoticeRestrictionPublication.Preserve(
                publishedState =
                    BidNoticeRestrictionPublishedState(
                        outcome = BidNoticeEnrichmentStatus.HAS_ROWS,
                        isRestricted = true,
                    ),
            ),
            BidNoticeRestrictionPublication.Preserve(
                publishedState =
                    BidNoticeRestrictionPublishedState(
                        outcome = BidNoticeEnrichmentStatus.NO_ROWS,
                        isRestricted = false,
                    ),
            ),
        )
    }

    @Test
    fun `근거가 없는 공고는 제한 없음 현재 결과를 게시한다`() {
        val decision =
            policy
                .decide(
                    BidNoticeRestrictionCompletionEvidence(
                        runNoticeIds = setOf(7),
                        confirmedHasRowsNoticeIds = emptySet(),
                        identifiedFailureNoticeIds = emptySet(),
                        hasUnidentifiedFailure = false,
                    ),
                ).single()

        assertThat(decision.currentAttemptStatus).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS)
        assertThat(decision.publication)
            .isEqualTo(
                BidNoticeRestrictionPublication.Publish(
                    outcome = BidNoticeEnrichmentStatus.NO_ROWS,
                ),
            )
    }

    @Test
    fun `판단 불가 공고는 UNKNOWN 시도를 기록하고 마지막 공식 결과를 보존한다`() {
        val previous =
            BidNoticeRestrictionPublishedState(
                outcome = BidNoticeEnrichmentStatus.HAS_ROWS,
                isRestricted = true,
            )

        val decision =
            policy
                .decide(
                    BidNoticeRestrictionCompletionEvidence(
                        runNoticeIds = setOf(7),
                        confirmedHasRowsNoticeIds = emptySet(),
                        identifiedFailureNoticeIds = emptySet(),
                        hasUnidentifiedFailure = false,
                        unknownNoticeIds = setOf(7),
                        publishedStates = mapOf(7L to previous),
                    ),
                ).single()

        assertThat(decision.currentAttemptStatus).isEqualTo(BidNoticeEnrichmentStatus.UNKNOWN)
        assertThat(decision.publication)
            .isEqualTo(BidNoticeRestrictionPublication.Preserve(previous))
    }

    @Test
    fun `판단 불가 근거는 정상 행이나 식별된 실패와 겹칠 수 없다`() {
        assertThatThrownBy {
            policy.decide(
                BidNoticeRestrictionCompletionEvidence(
                    runNoticeIds = setOf(1),
                    confirmedHasRowsNoticeIds = setOf(1),
                    identifiedFailureNoticeIds = emptySet(),
                    hasUnidentifiedFailure = false,
                    unknownNoticeIds = setOf(1),
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            policy.decide(
                BidNoticeRestrictionCompletionEvidence(
                    runNoticeIds = setOf(1),
                    confirmedHasRowsNoticeIds = emptySet(),
                    identifiedFailureNoticeIds = setOf(1),
                    hasUnidentifiedFailure = false,
                    unknownNoticeIds = setOf(1),
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `수집 범위 밖의 정상 또는 실패 근거는 거부한다`() {
        assertThatThrownBy {
            policy.decide(
                BidNoticeRestrictionCompletionEvidence(
                    runNoticeIds = setOf(1),
                    confirmedHasRowsNoticeIds = setOf(2),
                    identifiedFailureNoticeIds = emptySet(),
                    hasUnidentifiedFailure = false,
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            policy.decide(
                BidNoticeRestrictionCompletionEvidence(
                    runNoticeIds = setOf(1),
                    confirmedHasRowsNoticeIds = emptySet(),
                    identifiedFailureNoticeIds = setOf(2),
                    hasUnidentifiedFailure = false,
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `마지막 공식 상태와 boolean이 다르면 저장 계획을 만들기 전에 거부한다`() {
        assertThatThrownBy {
            BidNoticeRestrictionPublishedState(
                outcome = BidNoticeEnrichmentStatus.NO_ROWS,
                isRestricted = true,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            BidNoticeRestrictionPublication.Publish(BidNoticeEnrichmentStatus.FETCH_FAILED)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
