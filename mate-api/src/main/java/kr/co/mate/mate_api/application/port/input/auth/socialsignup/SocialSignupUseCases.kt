package kr.co.mate.mate_api.application.port.input.auth.socialsignup

import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.LocalDate
import java.time.OffsetDateTime

/** 현재 브라우저의 일회용 cookie로 진행 중인 Google 가입 정보를 조회한다. */
fun interface GetCurrentSocialSignupUseCase {
    /** 아직 소비되지 않은 가입 profile과 현재 필수 약관을 반환한다. */
    fun getCurrent(signupToken: String?): SocialSignupCurrentResult
}

/** 사용자가 확정한 profile과 약관 동의로 Google 가입을 원자적으로 완료한다. */
fun interface CompleteSocialSignupUseCase {
    /** Account·identity·agreement·WEB session을 만들고 가입 ticket을 소비한다. */
    fun complete(command: CompleteSocialSignupCommand): SignupResult
}

/** 가입 화면에 보여줄 Google 확인 이메일·제안 profile과 현재 필수 약관이다. */
class SocialSignupCurrentResult(
    val verifiedEmail: Email,
    val suggestedName: String?,
    val profileImageUrl: String?,
    val expiresAt: OffsetDateTime,
    val requiredAgreements: List<RequiredAgreementResult>,
) {
    /** provider profile 개인정보가 문자열 출력에 노출되지 않게 한다. */
    override fun toString(): String =
        "SocialSignupCurrentResult(expiresAt=$expiresAt, requiredAgreements=$requiredAgreements, profile=[REDACTED])"
}

/** 가입 화면과 완료 요청이 공유하는 현재 필수 약관 식별자다. */
data class RequiredAgreementResult(
    val code: AgreementCode,
    val version: String,
    val title: String,
)

/** cookie ticket과 사용자가 확정한 profile·약관 수락 목록이다. */
class CompleteSocialSignupCommand(
    val signupToken: String?,
    val name: String,
    val birthDate: LocalDate?,
    val mobilePhone: String?,
    val agreementAcceptances: List<AgreementAcceptanceCommand>,
) {
    /** ticket과 개인정보가 command logging에 포함되지 않게 한다. */
    override fun toString(): String = "CompleteSocialSignupCommand(profile=[REDACTED], ticket=[REDACTED])"
}

/** 사용자가 수락했다고 제출한 약관 code·version이다. */
data class AgreementAcceptanceCommand(
    val code: AgreementCode,
    val version: String,
)
