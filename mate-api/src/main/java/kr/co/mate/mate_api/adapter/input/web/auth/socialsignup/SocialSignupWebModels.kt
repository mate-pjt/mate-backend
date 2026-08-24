package kr.co.mate.mate_api.adapter.input.web.auth.socialsignup

import kr.co.mate.mate_api.application.port.input.auth.socialsignup.AgreementAcceptanceCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupCurrentResult
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import java.time.LocalDate
import java.time.OffsetDateTime

/** Google 가입 화면에서 사용자가 확정하는 profile과 현재 약관 수락 목록이다. */
class CompleteSocialSignupRequest(
    val name: String,
    val birthDate: LocalDate?,
    val mobilePhone: String?,
    val agreementAcceptances: List<AgreementAcceptanceRequest>,
) {
    /** ticket은 body가 아니라 HttpOnly cookie에서만 받아 application command에 결합한다. */
    fun toCommand(signupToken: String?): CompleteSocialSignupCommand =
        CompleteSocialSignupCommand(
            signupToken = signupToken,
            name = name,
            birthDate = birthDate,
            mobilePhone = mobilePhone,
            agreementAcceptances = agreementAcceptances.map { AgreementAcceptanceCommand(it.code, it.version) },
        )

    override fun toString(): String = "CompleteSocialSignupRequest(profile=[REDACTED], agreements=${agreementAcceptances.size})"
}

data class AgreementAcceptanceRequest(
    val code: AgreementCode,
    val version: String,
)

/** 가입 화면에 노출할 확인 이메일·제안 profile·만료 시각·필수 약관 계약이다. */
class SocialSignupCurrentResponse(
    val verifiedEmail: String,
    val suggestedName: String?,
    val profileImageUrl: String?,
    val expiresAt: OffsetDateTime,
    val requiredAgreements: List<RequiredAgreementResponse>,
)

data class RequiredAgreementResponse(
    val code: AgreementCode,
    val version: String,
    val title: String,
)

/** 개인정보 값 객체를 Web primitive 계약으로만 변환한다. */
fun SocialSignupCurrentResult.toResponse(): SocialSignupCurrentResponse =
    SocialSignupCurrentResponse(
        verifiedEmail = verifiedEmail.value,
        suggestedName = suggestedName,
        profileImageUrl = profileImageUrl,
        expiresAt = expiresAt,
        requiredAgreements =
            requiredAgreements.map { RequiredAgreementResponse(it.code, it.version, it.title) },
    )
