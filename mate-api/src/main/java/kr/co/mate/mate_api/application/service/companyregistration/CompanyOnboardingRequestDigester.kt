package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyregistration.CompanyOnboardingRequestDigest
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HexFormat

/** 정규화된 회사 onboarding 입력만 versioned canonical digest로 변환한다. */
@Component
class CompanyOnboardingRequestDigester {
    fun digestNumberOnly(businessNumber: BusinessNumber): CompanyOnboardingRequestDigest {
        val canonical = "$NUMBER_ONLY_VERSION:${businessNumber.value}"
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return CompanyOnboardingRequestDigest(HexFormat.of().formatHex(digest))
    }

    /** 사용자 확인 payload만 null-safe length-prefix canonical 값으로 만들어 등록 멱등성을 판정한다. */
    fun digestRegistration(
        proposalId: CompanyRegistrationProposalId,
        proposalRevision: CompanyRegistrationProposalRevision,
        documentId: java.util.UUID,
        versionId: java.util.UUID,
        confirmedProfile: CompanyRegistrationConfirmedProfile,
        primaryIndustryCode: CompanyRegistrationPrimaryIndustryCode,
    ): CompanyOnboardingRequestDigest {
        val canonical =
            listOf(
                REGISTRATION_VERSION,
                proposalId.value.toString(),
                documentId.toString(),
                versionId.toString(),
                proposalRevision.value.toString(),
                confirmedProfile.companyName,
                confirmedProfile.baseAddress,
                confirmedProfile.detailAddress,
                confirmedProfile.telephoneNumber,
                primaryIndustryCode.value,
            ).joinToString(separator = "", transform = ::canonicalField)
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return CompanyOnboardingRequestDigest(HexFormat.of().formatHex(digest))
    }

    private fun canonicalField(value: String?): String =
        if (value == null) {
            "N;"
        } else {
            "V${value.toByteArray(StandardCharsets.UTF_8).size}:$value;"
        }

    private companion object {
        const val NUMBER_ONLY_VERSION = "account-business-connection:v1"
        const val REGISTRATION_VERSION = "company-registration:v1"
    }
}
