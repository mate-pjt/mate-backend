package kr.co.mate.mate_api.domain.companyregistrationdispute

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class CompanyRegistrationDisputeReviewPolicyTest {
    private val policy = CompanyRegistrationDisputeReviewPolicy()
    private val decisionPolicy = CompanyRegistrationDisputeDecisionPolicy()

    @Test
    fun `인증 회사 응답 지연은 기한 직전에는 제외하고 정확히 같은 시각부터 포함한다`() {
        assertThat(reviewAt(DUE_AT.minusNanos(1))).isNull()

        assertThat(reviewAt(DUE_AT))
            .isEqualTo(
                CompanyRegistrationDisputeReviewRequirement(
                    CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE,
                    DUE_AT,
                ),
            )
    }

    @Test
    fun `합치기 요청이 없거나 같은 회사 검토이면 기한이 지나도 운영 대기열에 올리지 않는다`() {
        assertThat(
            policy.actionRequired(
                CompanyMergeCaseType.CROSS_COMPANY,
                CompanyMergeCaseStatus.REVIEW_PENDING,
                null,
                DUE_AT,
                null,
                DUE_AT.plusDays(1),
            ),
        ).isNull()
        assertThat(
            policy.actionRequired(
                CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW,
                CompanyMergeCaseStatus.REVIEW_PENDING,
                REQUESTED_AT,
                DUE_AT,
                null,
                DUE_AT.plusDays(1),
            ),
        ).isNull()
    }

    @Test
    fun `접수된 이의제기는 접수 시각을 기준으로 운영 심사가 필요하다`() {
        assertThat(
            policy.actionRequired(
                CompanyMergeCaseType.CROSS_COMPANY,
                CompanyMergeCaseStatus.APPEAL_SUBMITTED,
                REQUESTED_AT,
                DUE_AT,
                APPEALED_AT,
                DUE_AT.plusDays(1),
            ),
        ).isEqualTo(
            CompanyRegistrationDisputeReviewRequirement(
                CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                APPEALED_AT,
            ),
        )
    }

    @Test
    fun `유지와 재검토는 두 심사 사유에서 허용하고 인증 취소는 appeal에서만 허용한다`() {
        listOf(
            CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY,
            CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW,
        ).forEach { decision ->
            assertThat(decisionPolicy.allows(CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED, decision)).isTrue()
            assertThat(
                decisionPolicy.allows(CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE, decision),
            ).isTrue()
        }
        assertThat(
            decisionPolicy.allows(
                CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE,
            ),
        ).isTrue()
        assertThat(
            decisionPolicy.allows(
                CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE,
                CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE,
            ),
        ).isFalse()
    }

    @Test
    fun `재검토 기한은 판정 시각부터 정확히 7일이다`() {
        assertThat(decisionPolicy.nextDecisionDueAt(DUE_AT)).isEqualTo(DUE_AT.plusDays(7))
    }

    private fun reviewAt(asOf: OffsetDateTime) =
        policy.actionRequired(
            CompanyMergeCaseType.CROSS_COMPANY,
            CompanyMergeCaseStatus.REVIEW_PENDING,
            REQUESTED_AT,
            DUE_AT,
            null,
            asOf,
        )

    private companion object {
        val REQUESTED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-20T10:00:00+09:00")
        val DUE_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-27T10:00:00+09:00")
        val APPEALED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-26T10:00:00+09:00")
    }
}
