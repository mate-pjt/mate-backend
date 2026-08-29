package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import java.util.UUID

/** 회사 등록 제안이 현재 문서·검증 결과와 일치하는지 나타내는 owner 조회 상태다. */
enum class CompanyRegistrationProposalReadState {
    CURRENT,
    STALE,
}

/** OCR과 공식 검증에서 확정되어 가입 화면에서 수정할 수 없는 사업자 identity다. */
class CompanyRegistrationProposalIdentity(
    val businessNumber: BusinessNumber,
    val representativeName: String,
    val openingDate: String,
) {
    init {
        require(representativeName.isNotBlank()) { "Representative name must not be blank" }
        require(OPENING_DATE_PATTERN.matches(openingDate)) { "Opening date must use yyyyMMdd" }
    }

    override fun toString(): String = "CompanyRegistrationProposalIdentity(values=[REDACTED])"

    private companion object {
        val OPENING_DATE_PATTERN = Regex("^[0-9]{8}$")
    }
}

/** 증명서 OCR 회사명·전체 주소와 나라장터 전화번호를 출처별 정책에 맞춰 조립한 회사 profile이다. */
class CompanyRegistrationProposalProfile(
    val companyName: String?,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
) {
    init {
        listOf(companyName, baseAddress, detailAddress, telephoneNumber).forEach {
            require(it == null || it.isNotBlank()) { "Company registration profile values must not be blank" }
        }
    }

    override fun toString(): String = "CompanyRegistrationProposalProfile(values=[REDACTED])"
}

/** 증명서 기본정보와 비교할 나라장터 회사명·전체 주소의 선택적 snapshot이다. */
class CompanyRegistrationProposalPublicInformation(
    val companyName: String?,
    val businessAddress: String?,
) {
    init {
        listOf(companyName, businessAddress).forEach {
            require(it == null || it.isNotBlank()) { "Public company information values must not be blank" }
        }
    }

    override fun toString(): String = "CompanyRegistrationProposalPublicInformation(values=[REDACTED])"
}

/** 저장된 나라장터 주력 업종이 현재 active master와 정확히 일치할 때만 제공하는 한 건의 표시값이다. */
class CompanyRegistrationProposalPrimaryIndustry(
    val code: String,
    val name: String,
) {
    init {
        require(code.isNotBlank()) { "Primary industry code must not be blank" }
        require(name.isNotBlank()) { "Primary industry name must not be blank" }
    }

    override fun toString(): String = "CompanyRegistrationProposalPrimaryIndustry(values=[REDACTED])"
}

/** owner-scoped 읽기 결과이며 전체 업종 후보나 외부 응답 원문은 포함하지 않는다. */
class CompanyRegistrationProposalReadSnapshot(
    val proposalId: CompanyRegistrationProposalId,
    val revision: CompanyRegistrationProposalRevision?,
    val documentId: UUID,
    val versionId: UUID,
    val state: CompanyRegistrationProposalReadState,
    val identity: CompanyRegistrationProposalIdentity,
    val profile: CompanyRegistrationProposalProfile,
    val primaryIndustry: CompanyRegistrationProposalPrimaryIndustry?,
    val publicInformation: CompanyRegistrationProposalPublicInformation? = null,
) {
    init {
        require(state != CompanyRegistrationProposalReadState.CURRENT || revision != null) {
            "Current company registration proposal requires a revision"
        }
    }

    override fun toString(): String =
        "CompanyRegistrationProposalReadSnapshot(proposalId=$proposalId, documentId=$documentId, " +
            "versionId=$versionId, state=$state, values=[REDACTED])"
}
