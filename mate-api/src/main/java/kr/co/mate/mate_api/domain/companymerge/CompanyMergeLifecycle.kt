package kr.co.mate.mate_api.domain.companymerge

import java.time.Duration
import java.time.OffsetDateTime

/** 서로 다른 회사를 합칠지, 같은 회사의 기존 구성원만 검토할지 구분한다. */
enum class CompanyMergeCaseType {
    CROSS_COMPANY,
    IN_PLACE_MEMBER_REVIEW,
}

/** 회사 인증 직후 구성원 검토를 기다리는 현재 충돌 상태다. */
enum class CompanyMergeCaseStatus {
    REVIEW_PENDING,
    REJECTED,
    APPEAL_SUBMITTED,
    FINALIZED,
    CLEANUP_PENDING,
    CLEANUP_COMPLETED,
    VERIFICATION_CANCELLED,
}

/** 서로 다른 회사에서 사용자가 직접 관리한 설정을 이전할지 결정한다. */
enum class CompanyMergeManualSettingsDecision {
    PENDING,
    TRANSFER,
    SKIP,
    NOT_APPLICABLE,
}

/** 새 인증 회사와 보호 대상 회사가 다른 경우 적용할 최초 보호 기한을 계산한다. */
class CompanyMergeProtectionDeadlinePolicy(
    private val protectionDuration: Duration = Duration.ofDays(7),
) {
    init {
        require(!protectionDuration.isZero && !protectionDuration.isNegative) {
            "Company merge protection duration must be positive"
        }
    }

    /** 주입된 현재 시각에서 보호 기간만큼 지난 시각을 반환한다. */
    fun calculate(now: OffsetDateTime): OffsetDateTime = now.plus(protectionDuration)
}

/** 거절 직후 복구 여부를 결정할 수 있도록 3일 이의제기 기한을 계산한다. */
class CompanyMergeAppealDeadlinePolicy(
    private val appealDuration: Duration = Duration.ofDays(3),
) {
    init {
        require(!appealDuration.isZero && !appealDuration.isNegative)
    }

    fun calculate(rejectedAt: OffsetDateTime): OffsetDateTime = rejectedAt.plus(appealDuration)
}

/** 등록 결과에서 기준 회사와 검토 대상 회사, 사용자에게 보여줄 기한을 명시한다. */
data class CompanyMergeCaseSummary(
    val caseId: Long,
    val type: CompanyMergeCaseType,
    val status: CompanyMergeCaseStatus,
    val verifiedCompanyId: Long,
    val sourceCompanyId: Long,
    val revision: Long,
    val decisionDueAt: OffsetDateTime?,
) {
    init {
        require(caseId > 0L) { "Company merge case ID must be positive" }
        require(verifiedCompanyId > 0L && sourceCompanyId > 0L) { "Company merge company IDs must be positive" }
        require(revision > 0L) { "Company merge revision must be positive" }
        require((type == CompanyMergeCaseType.CROSS_COMPANY) == (decisionDueAt != null)) {
            "Only cross-company merge cases require a decision deadline"
        }
    }
}
