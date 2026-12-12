package kr.co.mate.mate_api.application.port.input.auth.oauth

import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import java.net.URI
import java.time.OffsetDateTime
import java.util.UUID

/** 브라우저를 Google 인증 화면으로 보낼 일회용 요청을 시작한다. */
fun interface StartGoogleOAuthUseCase {
    /**
     * 복귀할 프론트 주소를 검증하고, Google 인증에 필요한 일회용 로그인 시도를 저장한다.
     *
     * @param command 복귀할 프론트 주소와 프론트 내부 경로. 내부 경로가 없거나 안전하지 않으면 기본 내부 경로를 사용한다.
     * @return 저장한 시도의 ID, Google 이동 주소, 브라우저 확인용 비밀값과 만료 시각
     * @throws kr.co.mate.mate_api.global.exception.MateException 복귀할 프론트 주소가 허용 목록에 없는 경우
     */
    fun start(command: GoogleOAuthStartCommand): GoogleOAuthStartResult
}

/** Google 콜백을 검증해 기존 회원의 로그인 완료 대기 또는 신규 가입 시작으로 분기한다. */
fun interface CompleteGoogleOAuthUseCase {
    /**
     * 로그인 시도와 브라우저를 확인하고 Google 인증 결과와 후속 요청의 기한을 저장한다.
     * 세션·토큰은 아직 발급하지 않으며 동일한 시도 쿠키로 로그인 또는 가입 완료 API를 호출해야 한다.
     *
     * 이미 처리 중이거나 끝난 시도는 다시 처리하지 않는다.
     * 시도·브라우저 검증이나 현재 복귀 주소 검증에 실패하면 결과 대신 업무 오류를 전달한다.
     * 이 검증을 통과한 뒤 인증 취소 또는 후속 처리 실패가 발생하면 해당 시도와 복귀 주소를 담은 Failed를 반환한다.
     *
     * @param command Google이 돌려준 인증 정보와 로그인 시도 ID별 브라우저 확인용 원문 값
     * @return 기존 회원의 완료 요청 기한, 신규 가입 준비 결과 또는 복귀할 주소를 확인한 실패 결과
     * @throws kr.co.mate.mate_api.global.exception.MateException 시도가 없거나 만료·재사용됐거나,
     * 해당 시도의 브라우저 확인값이 없거나 일치하지 않거나, 저장된 복귀 주소가 현재 허용되지 않는 경우
     */
    fun complete(command: GoogleOAuthCallbackCommand): GoogleOAuthCallbackResult
}

/** OAuth 시작 요청의 프론트 복귀 주소와 프론트 내부 경로를 전달한다. */
data class GoogleOAuthStartCommand(
    val returnTo: String?,
    val returnOrigin: String,
    val provider: SocialAuthProvider = SocialAuthProvider.GOOGLE,
)

/**
 * Google 이동과 콜백의 브라우저 확인에 필요한 일회용 결과다.
 *
 * flowId는 DB에 저장한 로그인 시도의 ID다. browserBinding은 브라우저 확인용 임의 문자열이며
 * 프론트 주소나 사용자 정보를 담지 않는다. authorizationUri는 Google로 이동할 전체 주소다.
 */
class GoogleOAuthStartResult(
    val flowId: UUID,
    val authorizationUri: URI,
    val browserBinding: String,
    val expiresAt: OffsetDateTime,
) {
    /** 브라우저 바인딩 원문이 로그에 노출되지 않게 한다. */
    override fun toString(): String = "GoogleOAuthStartResult(flowId=$flowId, authorizationUri=[REDACTED], browserBinding=[REDACTED])"
}

/**
 * Google의 인증 응답과 로그인 시도 ID별 브라우저 확인용 원문 값을 전달한다.
 *
 * browserBinding의 키는 로그인 시도 ID이고 값은 해당 시도의 쿠키 원문이다.
 * 이 Map에 들어 있다는 사실만으로 시도나 브라우저가 검증된 것은 아니다.
 */
class GoogleOAuthCallbackCommand(
    val code: String?,
    val state: String?,
    val browserBinding: Map<UUID, String>,
    val providerError: String?,
    val provider: SocialAuthProvider = SocialAuthProvider.GOOGLE,
) {
    /** authorization code, state, cookie와 provider 상세가 로그에 노출되지 않게 한다. */
    override fun toString(): String = "GoogleOAuthCallbackCommand([REDACTED])"
}

/** 검증된 로그인 시도의 복귀 주소와, 응답 쿠키로 전달할 인증 결과를 HTTP 계층에 넘긴다. */
sealed interface GoogleOAuthCallbackResult {
    /** 검증을 통과해 이번 콜백에서 처리한 로그인 시도의 ID */
    val flowId: UUID

    /** 기존 회원의 Google 인증이 끝났으며 같은 시도 쿠키로 세션 발급을 요청할 수 있는 결과다. */
    data class ExistingAccount(
        val accountId: Long,
        val completionExpiresAt: OffsetDateTime,
        val returnTo: String,
        val returnOrigin: String,
        override val flowId: UUID,
    ) : GoogleOAuthCallbackResult

    /** 신규 사용자가 같은 시도 쿠키로 가입을 이어갈 기한과 원래 프론트의 복귀 정보다. */
    data class NewAccount(
        val signupExpiresAt: OffsetDateTime,
        val returnTo: String,
        val returnOrigin: String,
        override val flowId: UUID,
    ) : GoogleOAuthCallbackResult

    /** 외부 상세 없이 Web에 전달할 수 있는 안정적인 인증 오류다. */
    data class Failed(
        val errorCode: AuthenticationErrorCode,
        val returnOrigin: String,
        override val flowId: UUID,
    ) : GoogleOAuthCallbackResult
}
