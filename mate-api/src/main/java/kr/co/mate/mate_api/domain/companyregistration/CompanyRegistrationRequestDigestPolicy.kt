package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

/** 회사 등록 요청의 선택값을 같은 요청인지 비교할 수 있는 값으로 만든다. */
class CompanyRegistrationRequestDigestPolicy {
    /** 현재 회사 인증은 회사 ID로 구분하고, 직급을 직접 선택하는 기존 요청은 버전과 필드 순서를 보존한다. */
    fun digest(
        proposalId: CompanyRegistrationProposalId,
        proposalRevision: CompanyRegistrationProposalRevision,
        documentId: UUID,
        versionId: UUID,
        telephoneNumber: String?,
        primaryIndustryCode: CompanyRegistrationPrimaryIndustryCode,
        preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
        positionSelection: CompanyRegistrationPosition,
        conflictChoice: CompanyRegistrationConflictChoice?,
        businessNumberCorrectionChoice: CompanyRegistrationBusinessNumberCorrectionChoice? = null,
        manualProfile: CompanyRegistrationManualProfile? = null,
        industries: CompanyRegistrationIndustries? = null,
    ): CompanyOnboardingRequestDigest {
        val version =
            when {
                positionSelection is CompanyRegistrationPosition.KeepCurrent -> CURRENT_COMPANY_VERSION
                businessNumberCorrectionChoice != null -> CORRECTION_VERSION
                else -> EXISTING_VERSION
            }
        val values =
            buildList {
                add(version)
                add(proposalId.value.toString())
                add(documentId.toString())
                add(versionId.toString())
                add(proposalRevision.value.toString())
                add(telephoneNumber)
                add(primaryIndustryCode.value)
                add(preferredBidNoticeAmountRange?.name)
                when (positionSelection) {
                    is CompanyRegistrationPosition.KeepCurrent -> add(positionSelection.companyId.toString())
                    is CompanyRegistrationPositionSelection -> {
                        add(positionSelection.representative.toString())
                        add(positionSelection.positionName.value)
                    }
                }
                add(conflictChoice?.name)
                businessNumberCorrectionChoice?.let { add(it.name) }
                addAll(manualProfile?.digestValues().orEmpty())
                addAll(industries?.digestValues().orEmpty())
            }
        return hash(values)
    }

    /** rollout 이전 v3/v4 성공 row를 새 POST 계약에서도 replay할 수 있도록 당시 canonical digest를 재구성한다. */
    fun legacyDigest(
        proposalId: CompanyRegistrationProposalId,
        proposalRevision: CompanyRegistrationProposalRevision,
        documentId: UUID,
        versionId: UUID,
        confirmedProfile: CompanyRegistrationConfirmedProfile,
        primaryIndustryCode: CompanyRegistrationPrimaryIndustryCode,
        preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
        positionSelection: CompanyRegistrationPositionSelection,
        conflictChoice: CompanyRegistrationConflictChoice?,
    ): CompanyOnboardingRequestDigest {
        val values =
            buildList {
                add(if (conflictChoice == null) LEGACY_VERSION_V3 else LEGACY_VERSION_V4)
                add(proposalId.value.toString())
                add(documentId.toString())
                add(versionId.toString())
                add(proposalRevision.value.toString())
                add(confirmedProfile.companyName)
                add(confirmedProfile.baseAddress)
                add(confirmedProfile.detailAddress)
                add(confirmedProfile.telephoneNumber)
                add(primaryIndustryCode.value)
                preferredBidNoticeAmountRange?.let { add(it.name) }
                add(positionSelection.representative.toString())
                add(positionSelection.positionName.value)
                conflictChoice?.let { add(it.name) }
            }
        return hash(values)
    }

    private fun hash(values: List<String?>): CompanyOnboardingRequestDigest {
        val canonical = values.joinToString(separator = "", transform = ::canonicalField)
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
        const val CURRENT_COMPANY_VERSION = "company-registration:v7"
        const val EXISTING_VERSION = "company-registration:v5"
        const val CORRECTION_VERSION = "company-registration:v6"
        const val LEGACY_VERSION_V3 = "company-registration:v3"
        const val LEGACY_VERSION_V4 = "company-registration:v4"
    }
}
