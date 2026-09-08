package kr.co.mate.mate_api.application.port.input.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeInvalidationReason
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangePositionSnapshot
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import java.time.OffsetDateTime

/** 대기 요청과 실제 membership 성공을 구별하는 생성 결과다. */
enum class CompanyMembershipChangeCreateOutcome { CREATED, REUSED, NO_CHANGE }

/** CREATED/REUSED에는 request만, NO_CHANGE에는 쓰지 않은 membership만 담는다. */
data class CreateCompanyMembershipChangeRequestResult(
    val outcome: CompanyMembershipChangeCreateOutcome,
    val request: CompanyMembershipChangeRequestResult? = null,
    val membership: CompanyMembershipResult? = null,
)

/** 상세의 실행 가능 여부이며 요청을 실행할 때 현재 상태를 다시 확인한다. */
data class CompanyMembershipChangeRequestCapabilities(
    val canAccept: Boolean,
    val canReject: Boolean,
    val canCancel: Boolean,
    val blockingReason: String?,
)

/** 공개 요청 결과. 발행 당시 자격 전체는 포함하지 않으며, 과거 leaf 코드는 표시 이력으로 유지한다. */
data class CompanyMembershipChangeRequestResult(
    val changeRequestId: Long,
    val companyId: Long,
    val targetMembershipId: Long,
    val kind: CompanyMembershipChangeKind,
    val status: CompanyMembershipChangeRequestStatus,
    val requestVersion: Long,
    val expectedMembershipVersion: Long,
    val issuerAccountId: Long,
    val issuerName: String?,
    val beforePosition: CompanyMembershipChangePositionSnapshot,
    val beforePermissionCodes: Set<String>,
    val proposedPosition: CompanyMembershipChangePositionSnapshot?,
    val proposedPermissionCodes: Set<String>?,
    val proposedMembershipStatus: String,
    val createdAt: OffsetDateTime,
    val processedAt: OffsetDateTime?,
    val processedBy: Long?,
    val invalidationReason: CompanyMembershipChangeInvalidationReason?,
    val appliedMembershipVersion: Long?,
    val capabilities: CompanyMembershipChangeRequestCapabilities,
)

/** 권한·실효 상태·선택 필터가 같은 content와 전체 수다. */
data class CompanyMembershipChangeRequestPageResult(
    val content: List<CompanyMembershipChangeRequestResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Long,
)
