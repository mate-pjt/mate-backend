package kr.co.mate.mate_api.application.service.auth.oauth

import org.springframework.stereotype.Component
import java.net.URI

/** OAuth 전후 이동 경로를 서비스 내부 상대 경로로만 제한한다. */
@Component
class InternalReturnToPolicy {
    /**
     * 외부 URL·네트워크 경로·역슬래시·제어문자가 있으면 기본 경로로 대체한다.
     *
     * @param candidate 브라우저가 보낸 로그인 뒤 이동 경로. 없을 수 있다.
     * @param defaultPath 안전하지 않거나 없을 때 쓸 경로. 사용자 로그인은 공고 목록, 관리자 로그인은 관리자 첫 화면이다.
     * @return 같은 사이트 안의 상대 경로
     */
    fun normalize(
        candidate: String?,
        defaultPath: String = DEFAULT_RETURN_TO,
    ): String {
        val value = candidate?.takeIf { it.length <= MAX_LENGTH } ?: return defaultPath
        if (!value.startsWith('/') || value.startsWith("//") || '\\' in value || value.any(Char::isISOControl)) {
            return defaultPath
        }
        val uri = runCatching { URI(value) }.getOrNull() ?: return defaultPath
        if (uri.isAbsolute || uri.host != null || uri.userInfo != null) {
            return defaultPath
        }
        return value
    }

    companion object {
        const val DEFAULT_RETURN_TO = "/bids"
        const val MAX_LENGTH = 2048
    }
}
