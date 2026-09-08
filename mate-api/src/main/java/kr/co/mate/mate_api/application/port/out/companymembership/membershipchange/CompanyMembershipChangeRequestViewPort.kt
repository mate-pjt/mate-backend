package kr.co.mate.mate_api.application.port.out.companymembership.membershipchange

import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeInvalidationReason
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet

/** 조회·취소에 같은 담당자 범위를 적용하고, DB 원시 상태를 실제 적용 가능 상태로 설명한다. */
interface CompanyMembershipChangeRequestViewPort {
    /**
     * @param requestId 조회할 요청 ID
     * @param viewer 활성 조회 계정과 현재 담당자 자격. 본인 대상 조회에는 소속이 없어도 된다
     * @return 대상 본인 또는 담당자가 볼 수 있는 snapshot과 실효 상태. 범위 밖 또는 없으면 null
     */
    fun findVisible(
        requestId: Long,
        viewer: CompanyMembershipChangeViewer,
    ): CompanyMembershipChangeRequestView?

    /**
     * @param requestId 회사·요청 lock 아래 처리 중인 요청 ID
     * @return 권한 필터 없이 현재 전제를 계산한 view. 삭제됐으면 null. 외부 공개 전에 별도 자격 확인 필요
     */
    fun findCurrent(requestId: Long): CompanyMembershipChangeRequestView?

    /**
     * @param query 현재 담당자 또는 대상 본인의 페이지 조건
     * @return 권한과 실효 status를 같은 SQL predicate로 먼저 적용한 content와 count
     */
    fun findPage(query: CompanyMembershipChangeRequestPageReadQuery): CompanyMembershipChangeRequestPageReadModel
}

/** 현재 소속 version도 함께 전달해 조회 SQL이 도중 권한이 바뀐 담당자 snapshot을 사용하지 못하게 한다. */
data class CompanyMembershipChangeViewer(
    val accountId: Long,
    val membershipId: Long? = null,
    val companyId: Long? = null,
    val membershipVersion: Long? = null,
    val permissions: CompanyPermissionSet? = null,
)

/** status는 실효 상태이며 mine은 회사 담당자 범위 대신 대상 본인의 이력으로 한정한다. */
data class CompanyMembershipChangeRequestPageReadQuery(
    val viewer: CompanyMembershipChangeViewer,
    val mine: Boolean,
    val companyId: Long?,
    val targetMembershipId: Long?,
    val status: CompanyMembershipChangeRequestStatus?,
    val page: Int,
    val size: Int,
)

/** 이력 복원은 현재 catalog로 재승인하지 않으며 무효 사유만 별도로 전달한다. */
data class CompanyMembershipChangeRequestView(
    val request: CompanyMembershipChangeRequestRecord,
    val issuerName: String?,
    val effectiveInvalidationReason: CompanyMembershipChangeInvalidationReason?,
    val canManage: Boolean,
)

/** SQL 필터를 통과한 이력과 같은 조건의 전체 건수다. */
data class CompanyMembershipChangeRequestPageReadModel(
    val content: List<CompanyMembershipChangeRequestView>,
    val totalElements: Long,
)
