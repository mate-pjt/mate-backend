package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange.response

import kr.co.mate.mate_api.adapter.input.web.companymembership.response.CompanyMembershipMutationResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.toMutationResponse
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeCreateOutcome
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestResult
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeInvalidationReason
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangePositionSnapshot
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import java.time.OffsetDateTime

/** 생성은 201, 재사용과 동일 상태는 200이다. request와 membership은 동시에 채워지지 않는다. */
data class CreateCompanyMembershipChangeRequestResponse(
    val outcome: CompanyMembershipChangeCreateOutcome,
    val request: CompanyMembershipChangeRequestResponse?,
    val membership: CompanyMembershipMutationResponse?,
)

/** 발행 당시 표시한 직급 정의다. 현재 직급과 다를 수 있다. */
data class CompanyMembershipChangePositionResponse(
    val id: Long,
    val version: Long,
    val type: CompanyPositionType,
    val name: String,
)

/** 현재 요청에서 실행 가능한 본인 결정·담당자 취소와 일시 차단 사유다. */
data class CompanyMembershipChangeRequestCapabilitiesResponse(
    val canAccept: Boolean,
    val canReject: Boolean,
    val canCancel: Boolean,
    val blockingReason: String?,
)

/** 공개 요청 결과. 발행 당시 자격 전체는 포함하지 않으며, 과거 leaf 코드는 표시 이력으로 유지한다. */
data class CompanyMembershipChangeRequestResponse(
    val changeRequestId: Long,
    val companyId: Long,
    val targetMembershipId: Long,
    val kind: CompanyMembershipChangeKind,
    val status: CompanyMembershipChangeRequestStatus,
    val requestVersion: Long,
    val expectedMembershipVersion: Long,
    val issuerAccountId: Long,
    val issuerName: String?,
    val beforePosition: CompanyMembershipChangePositionResponse,
    val beforePermissionCodes: Set<String>,
    val proposedPosition: CompanyMembershipChangePositionResponse?,
    val proposedPermissionCodes: Set<String>?,
    val proposedMembershipStatus: String,
    val createdAt: OffsetDateTime,
    val processedAt: OffsetDateTime?,
    val processedBy: Long?,
    val invalidationReason: CompanyMembershipChangeInvalidationReason?,
    val appliedMembershipVersion: Long?,
    val capabilities: CompanyMembershipChangeRequestCapabilitiesResponse,
)

/** 권한·실효 상태·선택 필터가 같은 content와 전체 수다. */
data class CompanyMembershipChangeRequestPageResponse(
    val content: List<CompanyMembershipChangeRequestResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Long,
)

/**
 * @receiver 생성 use case가 반환한 요청 또는 실제 동일 소속
 * @return 생성 결과를 구분하는 HTTP 본문. 동일 상태만 membership을 포함한다
 */
fun CreateCompanyMembershipChangeRequestResult.toResponse() =
    CreateCompanyMembershipChangeRequestResponse(outcome, request?.toResponse(), membership?.toMutationResponse())

/**
 * @receiver 조회 권한이 확인된 고정 요청과 현재 유효 상태
 * @return 발행자 권한 감사 snapshot을 제외한 HTTP 상세
 */
fun CompanyMembershipChangeRequestResult.toResponse() =
    CompanyMembershipChangeRequestResponse(
        changeRequestId,
        companyId,
        targetMembershipId,
        kind,
        status,
        requestVersion,
        expectedMembershipVersion,
        issuerAccountId,
        issuerName,
        beforePosition.toResponse(),
        beforePermissionCodes,
        proposedPosition?.toResponse(),
        proposedPermissionCodes,
        proposedMembershipStatus,
        createdAt,
        processedAt,
        processedBy,
        invalidationReason,
        appliedMembershipVersion,
        CompanyMembershipChangeRequestCapabilitiesResponse(
            capabilities.canAccept,
            capabilities.canReject,
            capabilities.canCancel,
            capabilities.blockingReason,
        ),
    )

/**
 * @receiver 권한·상태 필터 이후 계산한 요청 페이지
 * @return 같은 권한 기준의 내용과 전체 수를 가진 HTTP 페이지
 */
fun CompanyMembershipChangeRequestPageResult.toResponse() =
    CompanyMembershipChangeRequestPageResponse(content.map { it.toResponse() }, page, size, totalElements, totalPages)

private fun CompanyMembershipChangePositionSnapshot.toResponse() = CompanyMembershipChangePositionResponse(id, version, type, name)
