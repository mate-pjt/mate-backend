package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companyregistration.CompanyOnboardingRequestDigest
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

/** 정규화된 회사 onboarding 입력만 versioned canonical digest로 변환한다. */
@Component
class CompanyOnboardingRequestDigester {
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
    ): CompanyOnboardingRequestDigest {
        val canonical =
            listOf(
                UNVERIFIED_REGISTRATION_VERSION,
                connectionId.toString(),
                preferredBidNoticeAmountRange?.name,
                positionSelection.representative.toString(),
                positionSelection.positionName.value,
            ).joinToString(separator = "", transform = ::canonicalField)
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return CompanyOnboardingRequestDigest(HexFormat.of().formatHex(digest))
    }

    /** 사용자 확인값을 `null -> N;`, 값 -> `V{UTF-8 바이트 길이}:{값};` 형식으로 연결해 등록 요청의 동일성을 판정한다. */
    fun digestRegistration(
        proposalId: CompanyRegistrationProposalId,
        proposalRevision: CompanyRegistrationProposalRevision,
        documentId: java.util.UUID,
        versionId: java.util.UUID,
        confirmedProfile: CompanyRegistrationConfirmedProfile,
        primaryIndustryCode: CompanyRegistrationPrimaryIndustryCode,
        preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
        positionSelection: CompanyRegistrationPositionSelection,
        conflictChoice: CompanyRegistrationConflictChoice? = null,
    ): CompanyOnboardingRequestDigest {
        // 선택이 없는 기존 등록은 v3 digest를 유지해 배포 직전 성공 요청도 같은 멱등 결과로 replay한다.
        val version = if (conflictChoice == null) REGISTRATION_VERSION_V3 else REGISTRATION_VERSION_V4
        val canonical =
            buildList {
                add(version)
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
                if (conflictChoice != null) add(conflictChoice.name)
            }.joinToString(separator = "", transform = ::canonicalField)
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
        const val UNVERIFIED_REGISTRATION_VERSION = "unverified-company-registration:v1"
        const val REGISTRATION_VERSION_V1 = "company-registration:v1"
        const val REGISTRATION_VERSION_V2 = "company-registration:v2"
        const val REGISTRATION_VERSION_V3 = "company-registration:v3"
        const val REGISTRATION_VERSION_V4 = "company-registration:v4"
    }
}
