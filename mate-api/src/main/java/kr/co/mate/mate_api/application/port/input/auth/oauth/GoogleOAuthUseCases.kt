package kr.co.mate.mate_api.application.port.input.auth.oauth

import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import java.net.URI
import java.time.OffsetDateTime

/** 브라우저를 Google 인증 화면으로 보낼 일회용 요청을 시작한다. */
fun interface StartGoogleOAuthUseCase {
    /** 안전한 내부 복귀 경로를 보존한 Google authorization URL과 브라우저 바인딩을 만든다. */
    fun start(command: GoogleOAuthStartCommand): GoogleOAuthStartResult
}

/** Google callback을 검증해 기존 회원 로그인 또는 신규 가입 시작으로 분기한다. */
fun interface CompleteGoogleOAuthUseCase {
    /** callback credential을 한 번만 소비하고 외부 검증 결과를 Account identity에 연결한다. */
    fun complete(command: GoogleOAuthCallbackCommand): GoogleOAuthCallbackResult
}

/** OAuth 시작 요청에서 보존할 수 있는 유일한 사용자 입력인 내부 복귀 경로다. */
data class GoogleOAuthStartCommand(
    val returnTo: String?,
)

/** Google 이동과 callback 브라우저 확인에 필요한 일회용 결과다. */
class GoogleOAuthStartResult(
    val authorizationUri: URI,
    val browserBinding: String,
    val expiresAt: OffsetDateTime,
) {
    /** 브라우저 바인딩 원문이 로그에 노출되지 않게 한다. */
    override fun toString(): String = "GoogleOAuthStartResult(authorizationUri=[REDACTED], browserBinding=[REDACTED])"
}

/** callback query와 HttpOnly cookie에서 받은 비밀값을 application 경계로 전달한다. */
class GoogleOAuthCallbackCommand(
    val code: String?,
    val state: String?,
    val browserBinding: String?,
    val providerError: String?,
) {
    /** authorization code, state, cookie와 provider 상세가 로그에 노출되지 않게 한다. */
    override fun toString(): String = "GoogleOAuthCallbackCommand([REDACTED])"
}

/** callback 처리 후 redirect와 cookie에 필요한 공개 가능한 결과만 전달한다. */
sealed interface GoogleOAuthCallbackResult {
    /** 기존 identity의 새 WEB session과 원래 내부 복귀 경로다. */
    data class ExistingAccount(
        val accountId: Long,
        val sessionId: java.util.UUID,
        val refreshToken: BrowserRefreshToken,
        val refreshExpiresAt: OffsetDateTime,
        val returnTo: String,
    ) : GoogleOAuthCallbackResult {
        /** refresh token 원문이 callback 결과 logging에 노출되지 않게 한다. */
        override fun toString(): String =
            "ExistingAccount(accountId=$accountId, sessionId=$sessionId, refreshToken=[REDACTED], returnTo=$returnTo)"
    }

    /** 아직 Account가 없는 Google subject와 Step 2가 사용할 최소 가입 후보 정보다. */
    data class NewAccount(
        val signupToken: String,
        val signupExpiresAt: OffsetDateTime,
        val returnTo: String,
    ) : GoogleOAuthCallbackResult {
        /** 가입 ticket 원문이 callback 결과 logging에 노출되지 않게 한다. */
        override fun toString(): String = "NewAccount(signupToken=[REDACTED], signupExpiresAt=$signupExpiresAt, returnTo=$returnTo)"
    }

    /** 외부 상세 없이 Web에 전달할 수 있는 안정적인 인증 오류다. */
    data class Failed(
        val errorCode: AuthenticationErrorCode,
    ) : GoogleOAuthCallbackResult
}
