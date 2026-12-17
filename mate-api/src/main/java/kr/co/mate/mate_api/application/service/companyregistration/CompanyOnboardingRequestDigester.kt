package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companyregistration.CompanyOnboardingRequestDigest
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationIndustries
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPosition
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationRequestDigestPolicy
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

/** 정규화된 회사 onboarding 입력만 versioned canonical digest로 변환한다. */
@Component
class CompanyOnboardingRequestDigester {
    private val registrationDigestPolicy = CompanyRegistrationRequestDigestPolicy()

    fun digestNumberOnly(businessNumber: BusinessNumber): CompanyOnboardingRequestDigest {
        val canonical = "$NUMBER_ONLY_VERSION:${businessNumber.value}"
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return CompanyOnboardingRequestDigest(HexFormat.of().formatHex(digest))
    }

    /** 사용자가 선택한 등록 정보만 포함하고 공개 회사값은 server source에서 다시 읽는다. */
    fun digestUnverifiedRegistration(
        connectionId: UUID,
        preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
        positionSelection: CompanyRegistrationPositionSelection,
        manualProfile: CompanyRegistrationManualProfile? = null,
        industries: CompanyRegistrationIndustries? = null,
    ): CompanyOnboardingRequestDigest {
        // 선택 사항이 없으면 이전 버전과 동일한 요청으로 판정한다.
        val canonical =
            (
                listOf(
                    UNVERIFIED_REGISTRATION_VERSION,
                    connectionId.toString(),
                    preferredBidNoticeAmountRange?.name,
                    positionSelection.representative.toString(),
                    positionSelection.positionName.value,
                ) + manualProfile?.digestValues().orEmpty() + industries?.digestValues().orEmpty()
            ).joinToString(separator = "", transform = ::canonicalField)
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return CompanyOnboardingRequestDigest(HexFormat.of().formatHex(digest))
    }

    /** 사용자가 확인한 값과 선택이 이전 요청과 같은지 판정할 수 있는 값을 만든다. */
    fun digestRegistration(
        proposalId: CompanyRegistrationProposalId,
        proposalRevision: CompanyRegistrationProposalRevision,
        documentId: UUID,
        versionId: UUID,
        telephoneNumber: String?,
        primaryIndustryCode: CompanyRegistrationPrimaryIndustryCode,
        preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
        positionSelection: CompanyRegistrationPosition,
        conflictChoice: CompanyRegistrationConflictChoice? = null,
        businessNumberCorrectionChoice: CompanyRegistrationBusinessNumberCorrectionChoice? = null,
        manualProfile: CompanyRegistrationManualProfile? = null,
        industries: CompanyRegistrationIndustries? = null,
    ): CompanyOnboardingRequestDigest =
        registrationDigestPolicy.digest(
            proposalId,
            proposalRevision,
            documentId,
            versionId,
            telephoneNumber,
            primaryIndustryCode,
            preferredBidNoticeAmountRange,
            positionSelection,
            conflictChoice,
            businessNumberCorrectionChoice,
            manualProfile,
            industries,
        )

    private fun canonicalField(value: String?): String =
        if (value == null) {
            "N;"
        } else {
            "V${value.toByteArray(StandardCharsets.UTF_8).size}:$value;"
        }

    private companion object {
        const val NUMBER_ONLY_VERSION = "account-business-connection:v1"
        const val UNVERIFIED_REGISTRATION_VERSION = "unverified-company-registration:v1"
    }
}
