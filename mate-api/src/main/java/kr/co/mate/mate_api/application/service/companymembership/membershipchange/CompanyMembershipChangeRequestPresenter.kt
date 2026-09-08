package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestResult
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestView
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeViewer
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeAccessQueryPort
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestPolicy
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState
import org.springframework.stereotype.Component

/** 고정 이력과 현재 실행 가능 안내를 공개 결과로 묶는다. 이 안내로 실제 mutation의 재검사를 생략하지 않는다. */
@Component
class CompanyMembershipChangeRequestPresenter(
    private val mergeAccess: CompanyMergeAccessQueryPort,
    private val memberships: CompanyMembershipTransactionPort,
) {
    /**
     * @param view 조회 권한과 실효 상태를 확인한 요청
     * @param viewer 현재 조회 계정. 원 발행자의 과거 자격으로 대신하지 않는다
     * @return 발행자 권한 snapshot을 제외한 공개 결과와 현재 실행 가능성
     */
    fun present(
        view: CompanyMembershipChangeRequestView,
        viewer: CompanyMembershipChangeViewer,
    ): CompanyMembershipChangeRequestResult {
        val r = view.request
        // 저장된 대기 상태와 현재 무효 사유를 결합해 지금 표시할 상태를 정한다.
        val status =
            if (r.status == CompanyMembershipChangeRequestStatus.PENDING && view.effectiveInvalidationReason != null) {
                CompanyMembershipChangeRequestStatus.INVALIDATED
            } else {
                r.status
            }
        val pending = status == CompanyMembershipChangeRequestStatus.PENDING
        // 현재 회사 변경 잠금과 관리자 수를 읽어 제출 가능 안내를 계산한다. 실제 명령에서 다시 확인한다.
        val locked =
            pending &&
                (
                    mergeAccess.findAccessState(viewer.accountId, r.companyId) == CompanyMergeAccessState.READ_ONLY_MEMBER ||
                        mergeAccess.findAccessState(r.targetAccountId, r.companyId) == CompanyMergeAccessState.READ_ONLY_MEMBER
                )
        val target = r.targetAccountId == viewer.accountId
        val policy = CompanyMembershipChangeRequestPolicy()
        val lastAdmin =
            pending &&
                target &&
                policy.reducesAdmin(r.proposal) &&
                policy.removesLastAdmin(r.proposal, memberships.countActiveAdmins(r.companyId))
        val blocking =
            view.effectiveInvalidationReason?.name ?: when {
                locked -> "COMPANY_CHANGE_LOCKED"
                lastAdmin -> "LAST_ADMIN_REQUIRED"
                else -> null
            }
        // 감사용 발행자 권한을 제외한 고정 이력과 현재 행동 가능 여부를 전달한다.
        return CompanyMembershipChangeRequestResult(
            r.id,
            r.companyId,
            r.targetMembershipId,
            r.proposal.kind,
            status,
            r.version,
            r.expectedMembershipVersion,
            r.issuerAccountId,
            view.issuerName,
            r.proposal.beforePosition,
            r.proposal.beforePermissions.toCodes(),
            r.proposal.proposedPosition,
            r.proposal.proposedPermissions?.toCodes(),
            if (r.proposal.kind ==
                CompanyMembershipChangeKind.REMOVE
            ) {
                "REMOVED"
            } else {
                "ACTIVE"
            },
            r.createdAt,
            r.processedAt,
            r.processedByAccountId,
            view.effectiveInvalidationReason,
            r.appliedMembershipVersion,
            CompanyMembershipChangeRequestCapabilities(
                pending && target && !locked && !lastAdmin,
                pending && target && !locked,
                pending && view.canManage && !locked,
                blocking,
            ),
        )
    }
}
