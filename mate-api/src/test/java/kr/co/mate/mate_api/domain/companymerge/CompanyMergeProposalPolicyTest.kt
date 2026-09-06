package kr.co.mate.mate_api.domain.companymerge

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class CompanyMergeProposalPolicyTest {
    private val policy = CompanyMergeProposalPolicy()
    private val proposedAt = OffsetDateTime.parse("2026-09-01T12:00:00Z")
    private val due = proposedAt.plusDays(7)

    @Test
    fun `최초 제안은 기존 보호 기한 미만에서만 허용하며 과거 제안을 연장하지 않는다`() {
        fun allowed(
            now: OffsetDateTime,
            old: OffsetDateTime? = null,
        ) = policy.canPropose(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.REVIEW_PENDING, false, old, due, now)
        assertThat(allowed(due.minusNanos(1))).isTrue()
        assertThat(allowed(due)).isFalse()
        assertThat(allowed(due.plusNanos(1))).isFalse()
        assertThat(allowed(proposedAt, proposedAt)).isFalse()
        assertThat(policy.calculateResponseDueAt(proposedAt)).isEqualTo(due)
    }

    @Test
    fun `응답과 timeout은 제안 시각 및 7일 마감에서 빈틈이나 겹침 없이 판정한다`() {
        fun respond(now: OffsetDateTime) =
            policy.canRespond(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.REVIEW_PENDING, false, proposedAt, due, null, now)

        fun timeout(now: OffsetDateTime) =
            policy.canOpenAfterTimeout(
                CompanyMergeCaseType.CROSS_COMPANY,
                CompanyMergeCaseStatus.REVIEW_PENDING,
                false,
                proposedAt,
                due,
                null,
                now,
            )
        assertThat(respond(proposedAt.minusNanos(1))).isFalse()
        assertThat(respond(proposedAt)).isTrue()
        assertThat(respond(due.minusNanos(1))).isTrue()
        assertThat(timeout(due.minusNanos(1))).isFalse()
        assertThat(respond(due)).isFalse()
        assertThat(timeout(due)).isTrue()
        assertThat(respond(due.plusNanos(1))).isFalse()
        assertThat(timeout(due.plusNanos(1))).isTrue()
    }

    @Test
    fun `이미 응답했거나 열렸거나 종료된 사건에는 timeout을 다시 적용하지 않는다`() {
        for (decision in CompanyMergeProposalResponseDecision.entries) {
            assertThat(
                policy.canOpenAfterTimeout(
                    CompanyMergeCaseType.CROSS_COMPANY,
                    CompanyMergeCaseStatus.REVIEW_PENDING,
                    false,
                    proposedAt,
                    due,
                    decision,
                    due,
                ),
            ).isFalse()
        }
        assertThat(
            policy.canOpenAfterTimeout(
                CompanyMergeCaseType.CROSS_COMPANY,
                CompanyMergeCaseStatus.REVIEW_PENDING,
                true,
                proposedAt,
                due,
                null,
                due,
            ),
        ).isFalse()
        for (status in CompanyMergeCaseStatus.entries.filter { it != CompanyMergeCaseStatus.REVIEW_PENDING }) {
            assertThat(policy.canOpenAfterTimeout(CompanyMergeCaseType.CROSS_COMPANY, status, false, proposedAt, due, null, due)).isFalse()
        }
        assertThat(
            policy.canOpenAfterTimeout(
                CompanyMergeCaseType.CROSS_COMPANY,
                CompanyMergeCaseStatus.REVIEW_PENDING,
                false,
                null,
                null,
                null,
                due,
            ),
        ).isFalse()
        assertThat(
            policy.canOpenAfterTimeout(
                CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW,
                CompanyMergeCaseStatus.REVIEW_PENDING,
                false,
                proposedAt,
                due,
                null,
                due,
            ),
        ).isFalse()
    }
}
