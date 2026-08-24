package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.auth.socialsignup.SocialSignupCookieWriter
import kr.co.mate.mate_api.application.port.input.auth.oauth.CompleteGoogleOAuthUseCase
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.StartGoogleOAuthUseCase
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI

/** Google OAuth navigation 요청을 application 결과에 맞는 cookie와 안전한 Web redirect로 변환한다. */
@RestController
@RequestMapping("/api/v1/auth/oauth/google")
@Tag(name = "Google 소셜 인증 API", description = "Google 인증 시작과 callback navigation API")
class GoogleOAuthController(
    private val startUseCase: StartGoogleOAuthUseCase,
    private val completeUseCase: CompleteGoogleOAuthUseCase,
    private val oauthCookieWriter: OAuthAttemptCookieWriter,
    private val completionCookieWriter: OAuthSessionCompletionCookieWriter,
    private val signupCookieWriter: SocialSignupCookieWriter,
    private val httpProperties: AuthenticationHttpProperties,
) {
    /** OAuth 거래와 브라우저 cookie를 만들고 Google authorization endpoint로 이동한다. */
    @Operation(summary = "Google 소셜 인증 시작")
    @GetMapping("/authorizations")
    fun authorize(
        @RequestParam(required = false) returnTo: String?,
    ): ResponseEntity<Void> {
        val result = startUseCase.start(GoogleOAuthStartCommand(returnTo))
        val builder = ResponseEntity.status(HttpStatus.FOUND).location(result.authorizationUri)
        oauthCookieWriter.write(result.browserBinding, result.expiresAt)?.let { cookie ->
            builder.header(HttpHeaders.SET_COOKIE, cookie.toString())
        }
        return builder.build()
    }

    /** callback secret을 한 번 소비하고 access token 없이 기존 로그인·신규 가입·실패 경로로 이동한다. */
    @Operation(summary = "Google 소셜 인증 callback")
    @GetMapping("/callback")
    fun callback(
        @RequestParam(required = false) code: String?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) error: String?,
        @CookieValue(name = OAuthAttemptCookieWriter.COOKIE_NAME, required = false) browserBinding: String?,
    ): ResponseEntity<Void> {
        val result = completeUseCase.complete(GoogleOAuthCallbackCommand(code, state, browserBinding, error))
        val builder =
            ResponseEntity
                .status(HttpStatus.FOUND)
                .location(result.redirectUri())
                .header(HttpHeaders.SET_COOKIE, oauthCookieWriter.clear().toString())
        if (result is GoogleOAuthCallbackResult.ExistingAccount) {
            completionCookieWriter.write(result.refreshToken, result.refreshExpiresAt)?.let { cookie ->
                builder.header(HttpHeaders.SET_COOKIE, cookie.toString())
            }
        }
        if (result is GoogleOAuthCallbackResult.NewAccount) {
            signupCookieWriter.write(result.signupToken, result.signupExpiresAt)?.let { cookie ->
                builder.header(HttpHeaders.SET_COOKIE, cookie.toString())
            }
        }
        return builder.build()
    }

    /** application 결과를 secret이나 외부 상세가 없는 고정 Web 경로로 바꾼다. */
    private fun GoogleOAuthCallbackResult.redirectUri(): URI =
        when (this) {
            is GoogleOAuthCallbackResult.ExistingAccount -> frontendUri(EXISTING_ACCOUNT_PATH, "returnTo", returnTo)
            is GoogleOAuthCallbackResult.NewAccount -> frontendUri(NEW_ACCOUNT_PATH, "returnTo", returnTo)
            is GoogleOAuthCallbackResult.Failed -> frontendUri(EXISTING_ACCOUNT_PATH, "error", errorCode.code)
        }

    /** exact frontend origin에 고정 path와 하나의 안전한 query 값만 결합한다. */
    private fun frontendUri(
        path: String,
        queryName: String,
        queryValue: String,
    ): URI =
        UriComponentsBuilder
            .fromUriString(httpProperties.frontendOrigin)
            .path(path)
            .queryParam(queryName, queryValue)
            .build()
            .encode()
            .toUri()

    private companion object {
        const val EXISTING_ACCOUNT_PATH = "/auth/callback"
        const val NEW_ACCOUNT_PATH = "/auth/signup"
    }
}
