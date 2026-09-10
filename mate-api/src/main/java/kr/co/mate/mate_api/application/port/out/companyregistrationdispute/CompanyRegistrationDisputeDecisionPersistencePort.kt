package kr.co.mate.mate_api.application.port.out.companyregistrationdispute

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import java.time.OffsetDateTime
import java.util.UUID

/** 운영 판정을 중복 없이 저장하고 사건과 관련 회사를 함께 변경한다. */
fun interface CompanyRegistrationDisputeDecisionPersistencePort {
    /**
     * 판정 감사 이력과 사건 변경을 함께 저장한다. 재검토는 별도 운영 개시로 기록하고 실제 source 신청·응답을 만들지 않는다.
     * 판정 시각은 잠근 실제 변경 대상의 선행 시각보다 이르지 않게 보정하고 마이크로초로 절삭한다.
     * 감사 이력과 최초·중복 응답은 같은 보정된 판정 시각을 반환한다.
     * KEEP의 후속 정리 시작은 문서 잠금 후 더 늦은 시각을 사용할 수 있으며 판정 시각보다 이르지 않다.
     * @param command 운영자와 요청 판정 시각, 기대 revision 및 멱등 요청 정보
     * @return 저장 결과 또는 쓰기 전 충돌. 같은 요청은 기존 판정 결과
     * @throws kr.co.mate.mate_api.global.exception.MateException 부분 저장을 완료하지 못하면 전체 transaction을 rollback한다.
     */
    fun decide(command: CompanyRegistrationDisputeDecisionPersistenceCommand): CompanyRegistrationDisputeDecisionPersistenceOutcome
}

data class CompanyRegistrationDisputeDecisionPersistenceCommand(
    val caseId: Long,
    val expectedRevision: Long,
    val idempotencyKey: UUID,
    val requestDigest: String,
    val decision: CompanyRegistrationDisputeDecision,
    val decisionReason: String,
    val userResponse: String,
    val actorPrincipal: String,
    val actorOperatorId: Long?,
    val decidedAt: OffsetDateTime,
)

sealed interface CompanyRegistrationDisputeDecisionPersistenceOutcome {
    data class Success(
        val caseId: Long,
        val reviewReason: CompanyRegistrationDisputeReviewReason,
        val decision: CompanyRegistrationDisputeDecision,
        val revision: Long,
        val status: CompanyMergeCaseStatus,
        val decidedAt: OffsetDateTime,
        val replayed: Boolean,
    ) : CompanyRegistrationDisputeDecisionPersistenceOutcome

    data object NotFound : CompanyRegistrationDisputeDecisionPersistenceOutcome

    data object RevisionConflict : CompanyRegistrationDisputeDecisionPersistenceOutcome

    data object StateConflict : CompanyRegistrationDisputeDecisionPersistenceOutcome

    data object IdempotencyConflict : CompanyRegistrationDisputeDecisionPersistenceOutcome
}
