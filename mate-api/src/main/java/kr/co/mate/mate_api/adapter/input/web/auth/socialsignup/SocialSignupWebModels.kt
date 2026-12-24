package kr.co.mate.mate_api.adapter.input.web.auth.socialsignup

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.AgreementAcceptanceCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.RequiredAgreementResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupAttemptCommand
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
    /**
     * body의 프로필·약관과 HTTP 경계에서 추출한 시도 확인 정보를 결합한다.
     * @param attempt query의 flowId, HttpOnly 쿠키와 Origin 헤더에서 읽은 확인 정보
     * @return application에 전달할 가입 완료 입력
     */
    fun toCommand(attempt: SocialSignupAttemptCommand): CompleteSocialSignupCommand =
        CompleteSocialSignupCommand(
            attempt = attempt,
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

/** 가입 화면과 공개 약관 화면에 보여 줄 현재 필수 약관 하나다. */
data class RequiredAgreementResponse(
    val code: AgreementCode,
    val version: String,
    val title: String,
    @field:Schema(description = "현재 버전의 약관 전문(평문). 미등록은 null", nullable = true)
    val content: String?,
)

/** 개인정보 값 객체를 Web primitive 계약으로만 변환한다. */
fun SocialSignupCurrentResult.toResponse(): SocialSignupCurrentResponse =
    SocialSignupCurrentResponse(
        verifiedEmail = verifiedEmail.value,
        suggestedName = suggestedName,
        profileImageUrl = profileImageUrl,
        expiresAt = expiresAt,
        requiredAgreements = requiredAgreements.map { it.toResponse() },
    )

/**
 * 약관 하나를 가입 화면과 공개 약관 화면이 함께 쓰는 응답 모양으로 바꾼다.
 * @receiver 현재 필수 약관
 * @return 코드·버전·제목·전문. 전문이 아직 등록되지 않았으면 content가 null이다.
 */
fun RequiredAgreementResult.toResponse(): RequiredAgreementResponse = RequiredAgreementResponse(code, version, title, content)
