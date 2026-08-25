package kr.co.mate.mate_api.application.port.input.companyregistration

import java.util.UUID

/** 인증 Account가 현재 회사 등록 제안 snapshot을 조회하는 사용자 application 경계다. */
fun interface GetCompanyRegistrationProposalUseCase {
    /** 소유권과 current 검증 관계가 확인된 제안을 반환한다. */
    fun get(query: GetCompanyRegistrationProposalQuery): CompanyRegistrationProposalResult
}

/** 인증 Account와 UUID 제안 식별자로 조회 범위를 제한하는 입력이다. */
data class GetCompanyRegistrationProposalQuery(
    val accountId: Long,
    val proposalId: UUID,
) {
    init {
        require(accountId > 0L) { "Company registration proposal account ID must be positive" }
    }
}

/** 가입 화면에 필요한 검증 identity와 회사 profile 제안만 제공한다. */
class CompanyRegistrationProposalResult(
    val proposalId: UUID,
    val revision: Int,
    val documentId: UUID,
    val versionId: UUID,
    val businessNumber: String,
    val representativeName: String,
    val openingDate: String,
    val companyName: String?,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val primaryIndustry: CompanyRegistrationProposalPrimaryIndustryResult?,
    val primaryIndustrySelectionRequired: Boolean,
    val companyProfile: SignupCompanyProfileResult,
) {
    override fun toString(): String =
        "CompanyRegistrationProposalResult(proposalId=$proposalId, revision=$revision, " +
            "documentId=$documentId, versionId=$versionId, values=[REDACTED])"
}

/** 가입 화면에 기본 표시할 현재 active 주력 업종 한 건이다. */
class CompanyRegistrationProposalPrimaryIndustryResult(
    val code: String,
    val name: String,
) {
    override fun toString(): String = "CompanyRegistrationProposalPrimaryIndustryResult(values=[REDACTED])"
}
