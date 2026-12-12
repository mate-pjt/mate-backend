package kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest

import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import java.time.OffsetDateTime

/** 회사에 제출할 소속 신청과 본인 취소를 처리한다. */
interface CompanyMembershipRequestCommandUseCase {
    /**
     * 활성 인증 회사가 같은 번호로 존재하는 미인증 원본에는 직접 ID를 지정해도 신청할 수 없다.
     * @param command 신청자와 가입할 회사, 희망 직급 및 메시지
     * @return 저장된 대기 신청
     * @throws kr.co.mate.mate_api.global.exception.MateException 신청 자격·입력이 잘못되거나 가입 대상 회사가 없으면 실패한다.
     */
    fun create(command: CreateCompanyMembershipRequestCommand): CompanyMembershipRequestResult

    fun cancel(command: CancelCompanyMembershipRequestCommand): CompanyMembershipRequestResult
}

/** 본인의 현재 또는 가장 최근 소속 신청을 조회한다. */
fun interface MyCompanyMembershipRequestQueryUseCase {
    fun get(query: MyCompanyMembershipRequestQuery): CompanyMembershipRequestResult
}

/** 회사 선택 뒤 신청자·회사·직급·신청 가능 여부를 한 번에 제공한다. */
fun interface CompanyMembershipApplicationContextUseCase {
    /**
     * 일반 가입이 가능한 회사의 신청 준비 정보를 조회한다.
     * @param query 신청자 계정과 대상 회사 ID
     * @return 신청자 및 회사 공개 정보, 희망 직급과 신청 가능 상태
     * @throws kr.co.mate.mate_api.global.exception.MateException 입력이 잘못되거나 가입할 회사가 없으면 실패한다.
     */
    fun get(query: CompanyMembershipApplicationContextQuery): CompanyMembershipApplicationContextResult
}

data class CreateCompanyMembershipRequestCommand(
    val accountId: Long,
    val companyId: Long,
    val representative: Boolean,
    val positionId: Long?,
    val proposedPositionName: String?,
    val message: String?,
)

data class CancelCompanyMembershipRequestCommand(
    val accountId: Long,
    val requestId: Long,
    val expectedVersion: Long,
)

data class MyCompanyMembershipRequestQuery(
    val accountId: Long,
)

data class CompanyMembershipApplicationContextQuery(
    val accountId: Long,
    val companyId: Long,
)

/** 신청 준비 화면에서 신청 불가 원인을 사용자 행동으로 연결하기 위한 상태다. */
enum class CompanyMembershipApplicationAvailability {
    AVAILABLE,
    GOOGLE_VERIFIED_EMAIL_REQUIRED,
    ACTIVE_MEMBERSHIP_EXISTS,
    PENDING_REQUEST_EXISTS,
    PENDING_INVITATION_EXISTS,
}

data class CompanyMembershipApplicationContextResult(
    val accountName: String?,
    val googleVerifiedEmail: Email?,
    val company: CompanyMembershipRequestCompanyResult,
    val positions: List<CompanyMembershipRequestPositionResult>,
    val availability: CompanyMembershipApplicationAvailability,
)

/** 신청 준비와 본인 신청 내역에 표시할 회사 정보다. 이름과 대표 업종을 확인할 수 없으면 각각 null이다. */
data class CompanyMembershipRequestCompanyResult(
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    val baseAddress: String?,
    val verificationStatus: CompanyVerificationStatus,
    val maskedRepresentativeName: String?,
    val primaryIndustryName: String?,
)

data class CompanyMembershipRequestPositionResult(
    val positionId: Long,
    val name: String,
)

/** 신청 요청값과 회사가 최종 적용한 값을 구분해 사용자에게 돌려주는 결과다. */
data class CompanyMembershipRequestResult(
    val requestId: Long,
    val company: CompanyMembershipRequestCompanyResult,
    val requestedRepresentative: Boolean,
    val requestedPositionId: Long?,
    val requestedPositionName: String?,
    val proposedPositionName: String?,
    val message: String?,
    val status: CompanyMembershipRequestStatus,
    val version: Long,
    val rejectionReason: String?,
    val appliedRepresentative: Boolean?,
    val appliedPositionId: Long?,
    val appliedPositionName: String?,
    val appliedMembershipId: Long?,
    val appliedRole: CompanyRole?,
    val appliedPermissions: Set<CompanyPermission>,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
)
