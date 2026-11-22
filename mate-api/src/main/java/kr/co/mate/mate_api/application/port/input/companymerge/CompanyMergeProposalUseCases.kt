package kr.co.mate.mate_api.application.port.input.companymerge

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision

/** 인증 회사의 적격 구성원이 기존 보호 기간 안에 최초 합치기 제안을 보낸다. */
fun interface ProposeCompanyMergeUseCase {
    /**
     * 최초 제안과 source 알림을 저장한다. 중복 제안은 기한을 연장하거나 알림을 다시 만들지 않는다.
     *
     * @param command 실제 target 구성원, case, 화면 revision과 선택적인 제안 메시지
     * @return 제안 저장 후 상세 정보 없는 case 요약과 응답 기한
     * @throws kr.co.mate.mate_api.global.exception.MateException 입력·권한·revision·보호 상태가 유효하지 않으면 실패한다.
     */
    fun propose(command: ProposeCompanyMergeCommand): CompanyMergeCaseResult
}

/** source의 신청 권한 보유자가 제안에 수락 또는 사유 있는 거절을 남긴다. */
fun interface RespondToCompanyMergeProposalUseCase {
    /**
     * 기한 내 응답을 한 번 저장한다. 수락은 검토만 열고 거절은 3일 이의제기 기간을 시작한다.
     *
     * @param command 실제 source 구성원, case, 화면 revision과 수락·거절 결정
     * @return 응답 후 source 자신에게 허용되는 case 결과
     * @throws kr.co.mate.mate_api.global.exception.MateException 거절 사유 누락, 권한·revision·응답 기한 충돌이면 실패한다.
     */
    fun respond(command: RespondToCompanyMergeProposalCommand): CompanyMergeCaseResult
}

/** 최초 제안의 actor와 optimistic revision을 전달하는 transport-independent 입력이다. */
data class ProposeCompanyMergeCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val message: String?,
)

/** 제안 응답 입력이며 reason은 DECLINE에서만 필수다. */
data class RespondToCompanyMergeProposalCommand(
    val actorAccountId: Long,
    val sourceCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val decision: CompanyMergeProposalResponseDecision,
    val reason: String?,
    val roundId: Long? = null,
)
