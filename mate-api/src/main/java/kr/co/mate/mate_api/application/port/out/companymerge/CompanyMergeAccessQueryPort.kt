package kr.co.mate.mate_api.application.port.out.companymerge

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState

/** 회사 충돌 처리 중 현재 사용자의 변경 범위와 초대 수락 가능 여부를 읽는 경계다. */
interface CompanyMergeAccessQueryPort {
    /** 같은 회사 안의 새 인증자만 관리자로 식별하고 나머지 기존 구성원은 읽기 전용으로 분류한다. */
    fun findAccessState(
        accountId: Long,
        companyId: Long,
    ): CompanyMergeAccessState

    /** 검토 대상 회사의 기존 초대가 새 소속을 만들지 못하도록 수락 정지 여부를 반환한다. */
    fun isInvitationAcceptanceBlocked(companyId: Long): Boolean
}
