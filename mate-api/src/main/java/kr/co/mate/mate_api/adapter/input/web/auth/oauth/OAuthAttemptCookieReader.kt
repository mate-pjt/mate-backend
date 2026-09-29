package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.util.UUID

/** 요청에 담긴 로그인 시도별 쿠키의 개수·형식을 검사하고, ID로 값을 찾을 수 있게 정리한다. */
@Component
class OAuthAttemptCookieReader {
    /**
     * 새 로그인 쿠키를 추가할 수 있도록, 요청에 담긴 임시 쿠키가 8개 미만인지 확인한다.
     *
     * DB의 로그인 기록 수가 아니라 이 요청으로 받은 쿠키 수를 검사한다.
     *
     * @param request 기존 로그인 시도별 임시 쿠키를 포함할 수 있는 로그인 시작 요청
     * @throws MateException 쿠키가 8개 이상이면 OAUTH_TOO_MANY_ATTEMPTS,
     * 이름·값의 형식이 잘못됐거나 같은 ID가 중복되면 OAUTH_REQUEST_INVALID
     */
    fun validateCanStart(request: HttpServletRequest) {
        val cookies = candidates(request)

        if (cookies.size >= MAX_ATTEMPTS) {
            throw MateException(
                AuthenticationErrorCode.OAUTH_TOO_MANY_ATTEMPTS,
            )
        }

        parse(cookies)
    }

    /**
     * 임시 쿠키들을 읽어 로그인 시도 ID를 키로, 쿠키의 browserBinding 원문을 값으로 하는 Map으로 정리한다.
     *
     * 여기서는 입력 형식만 확인한다. 이번 콜백에 해당하는 ID를 찾고 저장된 값과 비교하는 일은
     * 로그인 시도를 조회하는 서비스가 수행한다.
     *
     * @param request Google 콜백 또는 프론트의 로그인 완료 요청
     * @return ID별 browserBinding 원문. 임시 쿠키가 없으면 빈 Map
     * @throws MateException 쿠키가 8개를 초과하거나 이름·값의 형식이 잘못됐거나 같은 ID가 중복된 경우
     */
    fun read(request: HttpServletRequest): Map<UUID, String> {
        val cookies = candidates(request)

        if (cookies.size > MAX_ATTEMPTS) {
            throw invalidRequest()
        }

        return parse(cookies)
    }

    /**
     * 각 쿠키에서 ID와 원문 값을 읽어 Map으로 묶는다.
     * 같은 ID가 중복되면 어느 값을 사용할지 임의로 정하지 않도록 요청을 거절한다.
     */
    private fun parse(cookies: List<Cookie>): Map<UUID, String> {
        val bindings = mutableMapOf<UUID, String>()

        for (cookie in cookies) {
            val flowId = parseFlowId(cookie.name)
            val binding = cookie.value.orEmpty()

            if (!BINDING_PATTERN.matches(binding)) {
                throw invalidRequest()
            }

            if (bindings.containsKey(flowId)) {
                throw invalidRequest()
            }

            bindings[flowId] = binding
        }

        return bindings.toMap()
    }

    /** 서버가 생성하는 소문자 표준 UUID 표기만 쿠키 이름으로 허용한다. */
    private fun parseFlowId(cookieName: String): UUID {
        val suffix =
            cookieName.removePrefix(
                OAuthAttemptCookieWriter.COOKIE_NAME_PREFIX,
            )

        if (suffix.length != UUID_TEXT_LENGTH) {
            throw invalidRequest()
        }

        val flowId =
            try {
                UUID.fromString(suffix)
            } catch (_: IllegalArgumentException) {
                throw invalidRequest()
            }

        if (flowId.toString() != suffix) {
            throw invalidRequest()
        }

        return flowId
    }

    /** 쿠키 원문을 오류 메시지에 포함하지 않는다. */
    private fun invalidRequest(): MateException = MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)

    /** 상한 초과 여부를 알 수 있는 9개까지만 후보 목록에 담는다. */
    private fun candidates(request: HttpServletRequest): List<Cookie> =
        request.cookies
            .orEmpty()
            .asSequence()
            .filter {
                it.name.startsWith(
                    OAuthAttemptCookieWriter.COOKIE_NAME_PREFIX,
                )
            }.take(MAX_ATTEMPTS + 1)
            .toList()

    private companion object {
        const val MAX_ATTEMPTS = 8
        const val UUID_TEXT_LENGTH = 36

        // 서버가 생성한 32바이트 난수를 패딩 없는 Base64 URL 형식으로 표현하면 43자다.
        private val BINDING_PATTERN = Regex("[A-Za-z0-9_-]{43}")
    }
}
