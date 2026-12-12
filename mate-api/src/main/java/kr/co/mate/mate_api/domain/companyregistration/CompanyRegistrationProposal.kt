package kr.co.mate.mate_api.domain.companyregistration

import java.util.UUID

/** 기존 회사와 문서 검증을 완료한 신규 회사를 구분하는 회사 검증 상태다. */
enum class CompanyVerificationStatus {
    LEGACY,
    UNVERIFIED,
    VERIFIED,
}

/** V47 공식 검증 결과 row를 그대로 사용하는 회사 등록 제안 식별자다. */
@JvmInline
value class CompanyRegistrationProposalId(
    val value: UUID,
)

/** 변경된 제안의 stale 확정을 막는 양수 revision이다. */
@JvmInline
value class CompanyRegistrationProposalRevision(
    val value: Int,
) {
    init {
        require(value >= 1) { "Company registration proposal revision must be positive" }
    }
}

/** 회사 등록 request의 주력업종이 나라장터 기본값인지 사용자 선택인지 기록하는 값이다. */
enum class CompanyRegistrationPrimaryIndustrySource {
    NARA_ECHO,
    USER_SELECTED,
}

/** 사용자 API가 받는 업종 code를 저장 경계까지 정규화해 전달하는 값이다. */
@JvmInline
value class CompanyRegistrationPrimaryIndustryCode private constructor(
    val value: String,
) {
    init {
        require(value.isNotBlank()) { "Primary industry code is required" }
        require(value.length <= 20) { "Primary industry code exceeds storage limit" }
        require(value == value.trim()) { "Primary industry code must be normalized" }
    }

    override fun toString(): String = "[REDACTED]"

    companion object {
        fun of(rawValue: String): CompanyRegistrationPrimaryIndustryCode = CompanyRegistrationPrimaryIndustryCode(rawValue.trim())
    }
}

/** 확정 transaction에 전달할 주력업종 code와 그 선택 근거다. persistence가 active row ID로 해석한다. */
data class CompanyRegistrationPrimaryIndustrySelection(
    val industryCode: CompanyRegistrationPrimaryIndustryCode,
    val source: CompanyRegistrationPrimaryIndustrySource,
)

/** 보유 업종 목록을 생략한 등록에서는 유효한 나라장터 주력이 없을 때만 사용자가 주력을 정한다. */
sealed interface CompanyRegistrationPrimaryIndustryRequirement {
    /** request의 업종 code를 제안 정책과 대조한다. active row 여부는 persistence transaction에서 별도 확인한다. */
    fun select(requestedIndustryCode: CompanyRegistrationPrimaryIndustryCode): CompanyRegistrationPrimaryIndustrySelection

    data class NaraMapped(
        val industryCode: CompanyRegistrationPrimaryIndustryCode,
    ) : CompanyRegistrationPrimaryIndustryRequirement {
        override fun select(requestedIndustryCode: CompanyRegistrationPrimaryIndustryCode): CompanyRegistrationPrimaryIndustrySelection {
            require(requestedIndustryCode == industryCode) { "Nara primary industry must be echoed without replacement" }
            return CompanyRegistrationPrimaryIndustrySelection(
                industryCode = industryCode,
                source = CompanyRegistrationPrimaryIndustrySource.NARA_ECHO,
            )
        }
    }

    data object UserSelectionRequired : CompanyRegistrationPrimaryIndustryRequirement {
        override fun select(requestedIndustryCode: CompanyRegistrationPrimaryIndustryCode): CompanyRegistrationPrimaryIndustrySelection =
            CompanyRegistrationPrimaryIndustrySelection(
                industryCode = requestedIndustryCode,
                source = CompanyRegistrationPrimaryIndustrySource.USER_SELECTED,
            )
    }

    companion object {
        /** 현재 유효한 공식 primary industry code 유무로 확정 정책을 만든다. */
        fun fromProposedIndustryCode(industryCode: String?): CompanyRegistrationPrimaryIndustryRequirement =
            industryCode?.let(CompanyRegistrationPrimaryIndustryCode::of)?.let(::NaraMapped) ?: UserSelectionRequired
    }
}
