package kr.co.mate.mate_api.application.port.input.auth.socialsignup

import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** 같은 로그인 시도 쿠키와 시작 프론트에서 진행 중인 Google 가입 정보를 조회한다. */
fun interface GetCurrentSocialSignupUseCase {
    /**
     * Google 인증을 마친 미소비 가입 후보와 현재 필수 약관을 반환한다.
     * @param command 가입 화면의 flowId, 해당 시도 쿠키, 브라우저가 보낸 Origin
     * @return Google 확인 이메일·제안 프로필·현재 필수 약관과 가입 만료 시각
     * @throws SocialSignupTerminalException 후보 부재·시도 또는 쿠키 불일치·교체·소비는 INVALID, 기한 도달은 EXPIRED
     * @throws kr.co.mate.mate_api.global.exception.MateException 시작 프론트와 다르거나 더 이상 허용되지 않은 Origin
     */
    fun getCurrent(command: SocialSignupAttemptCommand): SocialSignupCurrentResult
}

/** 사용자가 확정한 프로필과 약관 동의로 같은 로그인 시도의 Google 가입을 원자적으로 완료한다. */
fun interface CompleteSocialSignupUseCase {
    /**
     * 가입 시도의 쿠키·Origin·상태·기한을 재검증하고 회원·identity·약관·WEB 세션을 함께 저장한다.
     * 성공한 가입 시도는 한 번만 소비한다. 중복 요청이나 성공 응답 유실 후 재시도는 토큰을 재발급하지 않는다.
     * @param command 가입 시도 확인 정보와 사용자가 입력한 프로필·약관 동의
     * @return 새 회원의 access token과 브라우저 refresh 세션
     * @throws SocialSignupTerminalException 유효하지 않거나 만료·소비·교체된 시도 또는 이미 연결된 Google 계정
     * @throws kr.co.mate.mate_api.global.exception.MateException Origin·프로필·약관 검증 실패 또는 저장 불변식 위반
     */
    fun complete(command: CompleteSocialSignupCommand): SignupResult
}

/** 가입 화면의 시도 ID와, 브라우저가 함께 전송한 해당 시도 쿠키·Origin이다. */
class SocialSignupAttemptCommand(
    val flowId: UUID,
    val browserBinding: String,
    val requestOrigin: String,
) {
    /** @return 브라우저 쿠키 원문을 숨긴 시도 식별 정보 */
    override fun toString(): String = "SocialSignupAttemptCommand(flowId=$flowId, binding=[REDACTED])"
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
        "SocialSignupCurrentResult(expiresAt=$expiresAt, requiredAgreements=${requiredAgreements.size}, profile=[REDACTED])"
}

/** 현재 필수 약관의 제목과 평문이다. 가입 완료 요청은 코드·버전만 받는다. */
data class RequiredAgreementResult(
    val code: AgreementCode,
    val version: String,
    val title: String,
    val content: String? = null,
)

/** 가입 시도 확인 정보와 사용자가 확정한 프로필·약관 수락 목록이다. */
class CompleteSocialSignupCommand(
    val attempt: SocialSignupAttemptCommand,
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
