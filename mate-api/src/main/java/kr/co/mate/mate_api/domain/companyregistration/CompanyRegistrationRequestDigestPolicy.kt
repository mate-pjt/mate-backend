package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

/** 인증 회사 등록의 현재·legacy canonical payload를 한 곳에서 SHA-256 digest로 만든다. */
class CompanyRegistrationRequestDigestPolicy {
    /** 증명서 기본정보를 제외한 현재 요청 필드만 묶어 배포 이후 멱등 동일성을 판정한다. */
    fun digest(
        proposalId: CompanyRegistrationProposalId,
        proposalRevision: CompanyRegistrationProposalRevision,
        documentId: UUID,
        versionId: UUID,
        telephoneNumber: String?,
        primaryIndustryCode: CompanyRegistrationPrimaryIndustryCode,
        preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
        positionSelection: CompanyRegistrationPositionSelection,
        conflictChoice: CompanyRegistrationConflictChoice?,
    ): CompanyOnboardingRequestDigest =
        hash(
            listOf(
                CURRENT_VERSION,
                proposalId.value.toString(),
                documentId.toString(),
                versionId.toString(),
                proposalRevision.value.toString(),
                telephoneNumber,
                primaryIndustryCode.value,
                preferredBidNoticeAmountRange?.name,
                positionSelection.representative.toString(),
                positionSelection.positionName.value,
                conflictChoice?.name,
            ),
        )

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
        const val CURRENT_VERSION = "company-registration:v5"
        const val LEGACY_VERSION_V3 = "company-registration:v3"
        const val LEGACY_VERSION_V4 = "company-registration:v4"
    }
}
