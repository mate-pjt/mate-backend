package kr.co.mate.mate_api.application.port.out.companymerge

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision
import java.time.OffsetDateTime

/**
 * 제안·응답과 그 알림을 회사·case 잠금 아래 하나의 transaction으로 저장한다.
 * 요청 시각은 마이크로초로 절삭하고 실제 선행 사건을 하한으로 보정하여 판정과 저장에 함께 사용한다.
 * 저장된 응답 기한은 이동하지 않는다.
 */
interface CompanyMergeProposalPersistencePort {
    /**
     * target의 실제 활성 소속·검토 권한과 revision을 재검증하고 최초 제안을 저장한다.
     *
     * @param command 정규화된 메시지와 주입 Clock의 사건 시각
     * @return 성공 revision 또는 쓰기 이전 접근·상태 충돌. 중복은 기한이나 알림을 변경하지 않는다.
     */
    fun propose(command: ProposeCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome

    /**
     * source의 실제 활성 소속·신청 권한과 마감을 재검증하고 응답을 저장한다.
     *
     * @param command 정규화된 응답과 주입 Clock의 사건 시각
     * @return 성공 revision 또는 쓰기 이전 접근·상태 충돌. 쓰기 이후 실패는 전체 transaction을 되돌린다.
     */
    fun respond(command: RespondToCompanyMergeProposalPersistenceCommand): CompanyMergePersistenceOutcome
}

/** 제안 저장의 대상·actor·동시 변경 확인값과 정규화된 메시지다. */
data class ProposeCompanyMergePersistenceCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val message: String?,
    val now: OffsetDateTime,
)

/** 응답 저장의 대상·actor·동시 변경 확인값과 실제 결정이다. */
data class RespondToCompanyMergeProposalPersistenceCommand(
    val actorAccountId: Long,
    val sourceCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val decision: CompanyMergeProposalResponseDecision,
    val reason: String?,
    val now: OffsetDateTime,
    val roundId: Long? = null,
)
