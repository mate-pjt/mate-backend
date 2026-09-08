package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestDecision
import java.util.UUID

/** 종류별 직급·최종 전체 권한과 재시도 key를 받는다. 회사와 실행 계정은 body로 받지 않는다. */
@Schema(description = "POSITION: positionId만, PERMISSIONS: permissionCodes만, POSITION_AND_PERMISSIONS: 둘 다, REMOVE: 둘 다 없음")
data class CreateCompanyMembershipChangeRequest(
    val requestKey: UUID,
    @field:Positive val expectedMembershipVersion: Long,
    val kind: CompanyMembershipChangeKind,
    @field:Positive val positionId: Long? = null,
    val permissionCodes: List<String>? = null,
) {
    /**
     * @return 종류가 허용하는 필드만 존재하면 true. false이면 HTTP 입력 검증 오류다
     */
    @AssertTrue(message = "변경 종류와 직급·권한 입력이 일치해야 합니다.")
    @Schema(hidden = true)
    fun isPayloadValid(): Boolean =
        when (kind) {
            CompanyMembershipChangeKind.POSITION -> positionId != null && permissionCodes == null
            CompanyMembershipChangeKind.PERMISSIONS -> positionId == null && permissionCodes != null
            CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS -> positionId != null && permissionCodes != null
            CompanyMembershipChangeKind.REMOVE -> positionId == null && permissionCodes == null
        }
}

/** 본인 결정은 조회한 요청 version과 UUID key를 사용한다. */
data class DecideCompanyMembershipChangeRequest(
    val requestKey: UUID,
    @field:Positive val expectedRequestVersion: Long,
    val decision: CompanyMembershipChangeRequestDecision,
)

/** 담당자의 명시 취소에 사용하는 요청 version과 재시도 key다. */
data class CancelCompanyMembershipChangeRequest(
    val requestKey: UUID,
    @field:Positive val expectedRequestVersion: Long,
)
