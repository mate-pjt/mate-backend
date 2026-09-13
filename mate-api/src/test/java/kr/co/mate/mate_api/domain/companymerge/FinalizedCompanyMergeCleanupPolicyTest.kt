package kr.co.mate.mate_api.domain.companymerge

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class FinalizedCompanyMergeCleanupPolicyTest {
    private val policy = FinalizedCompanyMergeCleanupPolicy()

    @Test
    fun `종료된 서로 다른 회사의 성공 사건만 등록한다`() {
        for (type in CompanyMergeCaseType.entries) {
            for (status in CompanyMergeCaseStatus.entries) {
                for (deleted in listOf(false, true)) {
                    assertThat(policy.canRegister(type, status, 1, 2, deleted))
                        .isEqualTo(type == CompanyMergeCaseType.CROSS_COMPANY && status == CompanyMergeCaseStatus.FINALIZED && deleted)
                }
            }
        }
        assertThat(policy.canRegister(CompanyMergeCaseType.CROSS_COMPANY, CompanyMergeCaseStatus.FINALIZED, 1, 1, true)).isFalse()
    }

    @Test
    fun `보호 대상은 원본 전체를 보류하고 이미 발행된 삭제 claim을 구별한다`() {
        assertThat(policy.blockingReason(true, false, false, false, false, false)).isNull()
        assertThat(
            policy.blockingReason(false, false, false, false, false, false),
        ).isEqualTo(FinalizedCompanyMergeCleanupFailure.INELIGIBLE_SOURCE)
        assertThat(
            policy.blockingReason(true, true, false, false, false, false),
        ).isEqualTo(FinalizedCompanyMergeCleanupFailure.ACTIVE_MEMBERSHIP)
        assertThat(
            policy.blockingReason(true, false, true, false, false, false),
        ).isEqualTo(FinalizedCompanyMergeCleanupFailure.PROTECTED_IDENTITY)
        assertThat(
            policy.blockingReason(true, false, false, true, false, false),
        ).isEqualTo(FinalizedCompanyMergeCleanupFailure.OTHER_CLEANUP)
        assertThat(
            policy.blockingReason(true, false, false, false, true, false),
        ).isEqualTo(FinalizedCompanyMergeCleanupFailure.PROTECTED_DOCUMENT)
        assertThat(
            policy.blockingReason(true, false, false, false, true, true),
        ).isEqualTo(FinalizedCompanyMergeCleanupFailure.PURGE_ALREADY_IN_FLIGHT)
    }
}
