package kr.co.mate.mate_api.domain.companymembership.membershipchange

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 동의 화면에서 보여 준 직급 정의를 보존한다. 현재 직급 이름이나 version으로 덮어쓰지 않는다. */
data class CompanyMembershipChangePositionSnapshot(
    val id: Long,
    val version: Long,
    val type: CompanyPositionType,
    val name: String,
) {
    init {
        if (id <= 0 || version <= 0 || name.isBlank() || name != name.trim() || name.length > 30 || name.any { it.isISOControl() }) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "변경 요청의 직급 snapshot이 유효하지 않습니다.")
        }
    }
}

/**
 * 요청 당시 전체 상태와 고정 제안을 보존한다. 현재 자격 검증은 생성 시 정책이 담당한다.
 * REMOVE는 제안 직급·권한이 없으며 소속 종료를 뜻한다. 직급만 변경할 때 권한은 그대로 유지하되
 * 대표자 지정은 직급과 전체 ADMIN을 함께 반영하므로 예외다. 원 발행자의 권한은 감사 snapshot으로 남는다.
 */
data class CompanyMembershipChangeProposal(
    val kind: CompanyMembershipChangeKind,
    val beforePosition: CompanyMembershipChangePositionSnapshot,
    val beforePermissions: CompanyMembershipChangePermissionSnapshot,
    val proposedPosition: CompanyMembershipChangePositionSnapshot?,
    val proposedPermissions: CompanyMembershipChangePermissionSnapshot?,
    val issuerPermissions: CompanyMembershipChangePermissionSnapshot,
) {
    init {
        val remove = kind == CompanyMembershipChangeKind.REMOVE
        if (remove != (proposedPosition == null && proposedPermissions == null) ||
            (!remove && (proposedPosition == null || proposedPermissions == null))
        ) {
            throw invalidProposal()
        }
        if (kind == CompanyMembershipChangeKind.PERMISSIONS && beforePosition != proposedPosition) throw invalidProposal()
        if (kind == CompanyMembershipChangeKind.POSITION &&
            proposedPosition?.type != CompanyPositionType.REPRESENTATIVE &&
            beforePermissions != proposedPermissions
        ) {
            throw invalidProposal()
        }
    }

    /**
     * 신규 제안 저장 시 전체 집합 완비와 대표자 ADMIN을 현재 규칙으로 확인한다. 과거 요청 조회에는 호출하지 않는다.
     * @throws MateException 알 수 없는 leaf, 기본 권한 누락 또는 대표자의 ADMIN 누락인 경우
     */
    fun validateForCreation() {
        beforePermissions.toCurrentPermissions()
        issuerPermissions.toCurrentPermissions()
        val proposed = proposedPermissions?.toCurrentPermissions()
        if (proposedPosition?.type == CompanyPositionType.REPRESENTATIVE &&
            proposed?.containsAll(CompanyPermissionPresetRegistry.adminPermissions) != true
        ) {
            throw invalidProposal()
        }
    }

    private fun invalidProposal(): MateException =
        MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "변경 종류와 제안한 직급·권한 snapshot이 일치하지 않습니다.")
}
