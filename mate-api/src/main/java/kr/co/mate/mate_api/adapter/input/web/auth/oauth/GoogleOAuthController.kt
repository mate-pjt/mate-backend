package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.application.port.input.auth.oauth.CompleteGoogleOAuthUseCase
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackResult
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.StartGoogleOAuthUseCase
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.util.UUID

/** Google OAuth navigation 요청을 application 결과에 맞는 cookie와 안전한 Web redirect로 변환한다. */
@RestController
@RequestMapping("/api/v1/auth/oauth/google")
@Tag(name = "Google 소셜 인증 API", description = "Google 인증 시작과 callback navigation API")
class GoogleOAuthController(
    private val startUseCase: StartGoogleOAuthUseCase,
    private val completeUseCase: CompleteGoogleOAuthUseCase,
    private val oauthCookieWriter: OAuthAttemptCookieWriter,
    private val attemptCookieReader: OAuthAttemptCookieReader,
) {
    /**
     * 로그인 시작 입력을 검사하고 시도별 임시 쿠키와 Google 이동 응답을 만든다.
     *
     * @param returnTo 로그인 이후 프론트 내부에서 이동할 경로. 생략할 수 있다.
     * @param query 복귀할 프론트 주소인 returnOrigin을 비어 있지 않은 값 하나로 포함해야 하는 쿼리
     * @param request 기존 로그인 시도별 임시 쿠키를 읽을 HTTP 요청
     * @return Google 이동 주소와 임시 쿠키를 담고, 캐시·Referer 전달을 금지한 302 응답
     * @throws MateException returnOrigin 입력이나 임시 쿠키 입력이 유효하지 않은 경우
     */
    @Operation(summary = "Google 소셜 인증 시작")
    @GetMapping("/authorizations")
    fun authorize(
        @RequestParam(required = false) returnTo: String?,
        @RequestParam query: MultiValueMap<String, String>,
        request: HttpServletRequest,
    ): ResponseEntity<Void> {
        val returnOrigin = (
            query["returnOrigin"]
                ?.singleOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        )

        // 새 로그인 기록을 만들기 전에 브라우저가 보낸 임시 쿠키의 개수와 형식을 검사한다.
        attemptCookieReader.validateCanStart(request)

        val result = startUseCase.start(GoogleOAuthStartCommand(returnTo = returnTo, returnOrigin = returnOrigin))
        val builder =
            ResponseEntity
                .status(HttpStatus.FOUND)
                .location(result.authorizationUri)
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
        oauthCookieWriter
            .write(
                flowId = result.flowId,
                browserBinding = result.browserBinding,
                expiresAt = result.expiresAt,
            )?.let { cookie ->
                builder.header(HttpHeaders.SET_COOKIE, cookie.toString())
            }
        return builder.build()
    }

    /**
     * Google 콜백을 처리하고 검증된 프론트의 로그인 완료·가입·오류 화면으로 이동시킨다.
     *
     * @param code Google이 발급한 인증 코드. 인증이 취소되면 없을 수 있다.
     * @param state 로그인 시작 때 Google에 전달했다가 돌려받은 요청 식별용 비밀값
     * @param error Google이 인증 취소나 실패를 알릴 때 전달하는 오류 값
     * @param request 로그인 시도별 브라우저 확인 쿠키를 읽을 HTTP 요청
     * @return 복귀 주소와 로그인·가입 쿠키 유지 또는 실패 시 삭제 지시를 담고, 캐시·Referer 전달을 금지한 302 응답
     * @throws MateException 입력이나 로그인 검증 실패가 예외로 전달된 경우.
     * 이 경우 redirect와 쿠키 삭제 응답을 만들지 않고 공통 오류 처리기로 넘긴다.
     */
    @Operation(summary = "Google 소셜 인증 callback")
    @GetMapping("/callback")
    fun callback(
        @RequestParam(required = false) code: String?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) error: String?,
        request: HttpServletRequest,
    ): ResponseEntity<Void> {
        val command =
            GoogleOAuthCallbackCommand(
                code = code,
                state = state,
                browserBinding = attemptCookieReader.read(request),
                providerError = error,
            )

        // 로그인 시도와 복귀 주소를 확인한 결과가 있어야 이동할 프론트와 삭제할 쿠키를 결정할 수 있다.
        val result = completeUseCase.complete(command)

        val builder =
            ResponseEntity
                .status(HttpStatus.FOUND)
                .location(result.redirectUri())
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
        if (result is GoogleOAuthCallbackResult.Failed) {
            builder.header(HttpHeaders.SET_COOKIE, oauthCookieWriter.clear(result.flowId).toString())
        } else {
            // Google 인증 때 확인한 같은 비밀값을 해당 로그인 또는 가입의 완료 기한까지 유지한다.
            val binding =
                command.browserBinding[result.flowId]
                    ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
            val expiresAt =
                when (result) {
                    is GoogleOAuthCallbackResult.ExistingAccount -> result.completionExpiresAt
                    is GoogleOAuthCallbackResult.NewAccount -> result.signupExpiresAt
                    is GoogleOAuthCallbackResult.Failed -> error("실패 결과는 쿠키를 유지할 수 없습니다.")
                }
            val cookie =
                oauthCookieWriter.write(result.flowId, binding, expiresAt)
                    ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_EXPIRED)
            builder.header(HttpHeaders.SET_COOKIE, cookie.toString())
        }
        return builder.build()
    }

    /** application 결과를 secret이나 외부 상세가 없는 고정 Web 경로로 바꾼다. */
    private fun GoogleOAuthCallbackResult.redirectUri(): URI =
        when (this) {
            is GoogleOAuthCallbackResult.ExistingAccount ->
                frontendUri(
                    origin = returnOrigin,
                    path = EXISTING_ACCOUNT_PATH,
                    queryName = "returnTo",
                    queryValue = returnTo,
                    flowId = flowId,
                )

            is GoogleOAuthCallbackResult.NewAccount ->
                frontendUri(
                    origin = returnOrigin,
                    path = NEW_ACCOUNT_PATH,
                    queryName = "returnTo",
                    queryValue = returnTo,
                    flowId = flowId,
                )

            is GoogleOAuthCallbackResult.Failed ->
                frontendUri(
                    origin = returnOrigin,
                    path = EXISTING_ACCOUNT_PATH,
                    queryName = "error",
                    queryValue = errorCode.code,
                )
        }

    /** exact frontend origin에 고정 path와 하나의 안전한 query 값만 결합한다. */
    private fun frontendUri(
        origin: String,
        path: String,
        queryName: String,
        queryValue: String,
        flowId: UUID? = null,
    ): URI {
        val builder =
            UriComponentsBuilder
                .fromUriString(origin)
                .path(path)
                .queryParam(queryName, queryValue)

        if (flowId != null) {
            builder.queryParam("flowId", flowId)
        }

        return builder
            .build()
            .encode()
            .toUri()
    }

    private companion object {
        const val EXISTING_ACCOUNT_PATH = "/auth/callback"
        const val NEW_ACCOUNT_PATH = "/auth/signup"
    }
}
