package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState

/** 활성 소속과 같은 조회에서 읽은 합치기 제한을 함께 전달하는 내부 조회 문맥이다. */
data class CompanyMembershipReadActor(
    val membership: CompanyMembershipRecord,
    val mergeAccessState: CompanyMergeAccessState,
) {
    /** 합치기 제한만 반영한다. true여도 개별 권한 검사가 필요하고, false이면 본인 변경을 포함한 팀 변경 행동을 표시하지 않는다. */
    val canMutate: Boolean = mergeAccessState != CompanyMergeAccessState.READ_ONLY_MEMBER
}
