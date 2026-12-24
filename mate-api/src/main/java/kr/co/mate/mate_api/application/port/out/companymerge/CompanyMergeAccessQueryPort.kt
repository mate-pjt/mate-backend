package kr.co.mate.mate_api.application.port.out.companymerge

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState

/** 회사 충돌 처리 중 현재 사용자의 변경 범위와 초대 수락 가능 여부를 읽는 경계다. */
interface CompanyMergeAccessQueryPort {
    /** 같은 회사 안의 새 인증자만 관리자로 식별하고 나머지 기존 구성원은 읽기 전용으로 분류한다. */
    fun findAccessState(
        accountId: Long,
        companyId: Long,
    ): CompanyMergeAccessState

    /**
     * 회사 변경이 막힌 기존 구성원이라도 회사를 나갈 수 있는지 확인한다.
     *
     * 같은 회사의 구성원 검토는 최초 인증자가 끝낼 때까지 기한이 없어, 나머지 구성원을 붙잡아 두지 않는다.
     * 다른 회사와 합치는 검토의 원본 구성원은 합치기 결과가 정해질 때까지 나갈 수 없다.
     *
     * @param accountId 나가려는 계정
     * @param companyId 그 계정이 속한 회사
     * @return 구성원 검토가 진행 중이고 최초 인증자가 아니면 true, 검토가 없거나 다른 회사와 합치는 검토이면 false
     */
    fun canLeaveDuringMemberReview(
        accountId: Long,
        companyId: Long,
    ): Boolean

    /** 검토 대상 회사의 기존 초대가 새 소속을 만들지 못하도록 수락 정지 여부를 반환한다. */
    fun isInvitationAcceptanceBlocked(companyId: Long): Boolean
}
