package kr.co.mate.mate_api.application.port.input.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseSummary
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationMode
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import java.util.UUID

/** 증명서 밖의 사용자 선택값과 공식 검증 proposal을 하나의 회사 등록으로 확정하는 입력 경계다. */
fun interface RegisterVerifiedCompanyUseCase {
    /**
     * 공식 회사 제안을 확정한다. 본인 회사 인증은 ID를 보존하고 외부인의 REUSE는 별도 회사와 합치기 제안이다.
     * 현재 회사 ID를 지정하면 해당 소속의 직급을 유지한다. 소속이 달라져도 새 회사나 통합 제안으로 전환하지 않는다.
     * 같은 요청 키에 다른 회사 ID나 직급 선택을 보내면 이전 성공 결과를 반환하지 않는다.
     * 수기 값이 있으면 같은 transaction에서 함께 저장하고, 수기 값 저장이 실패하면 등록도 하지 않는다.
     * @param command 공식 제안과 계정 식별값 및 증명서 밖의 사용자 선택
     * @return 인증 회사·실제 최초 소속과 등록 방식, 필요한 경우 source와 연결한 case 요약
     * @throws kr.co.mate.mate_api.global.exception.MateException 입력·인증·권한·상태·멱등 충돌이면 실패한다.
     */
    fun register(command: RegisterVerifiedCompanyCommand): RegisteredCompanyResult
}

/** HTTP 요청의 보강정보·사용자 선택값과 proposal 식별자를 application service로 전달한다. */
class RegisterVerifiedCompanyCommand(
    val accountId: Long,
    val idempotencyKey: UUID,
    val proposalId: UUID,
    val proposalRevision: Int,
    val documentId: UUID,
    val versionId: UUID,
    val telephoneNumber: String?,
    val primaryIndustryCode: String,
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
    val representative: Boolean?,
    val positionName: String?,
    val conflictChoice: CompanyRegistrationConflictChoice? = null,
    val businessNumberCorrectionChoice: CompanyRegistrationBusinessNumberCorrectionChoice? = null,
    /** 공개 실적 조회 실패로 직접 입력한 값. null이면 수기 값을 저장하지 않는다. */
    val manualProfile: CompanyRegistrationManualProfile? = null,
    /** 새 회사는 전체 목록을 받는다. 기존 회사 인증은 보유 업종을 유지하고 주력과 추가 업종을 합쳐 활성 업종을 최대 100개까지 허용한다. */
    val industryCodes: List<String?>? = null,
    val verifyCurrentCompanyId: Long? = null,
) {
    init {
        require(accountId > 0L) { "Company registration account ID must be positive" }
    }

    override fun toString(): String =
        "RegisterVerifiedCompanyCommand(accountId=$accountId, idempotencyKey=$idempotencyKey, " +
            "proposalId=$proposalId, documentId=$documentId, versionId=$versionId, request=[REDACTED])"
}

/** 새 인증 회사를 만들거나 기존 미인증 회사를 인증한 결과다. */
data class RegisteredCompanyResult(
    val companyId: Long,
    val membershipId: Long,
    val role: CompanyRole,
    val documentStatus: CompanyDocumentVersionStatus,
    val positionId: Long,
    val positionName: String,
    val representative: Boolean,
    val verificationStatus: CompanyVerificationStatus,
    val registrationMode: CompanyRegistrationMode,
    val conflict: CompanyMergeCaseSummary? = null,
)
