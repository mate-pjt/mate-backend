package kr.co.mate.mate_api.application.service.auth.oauth

import org.springframework.stereotype.Component
import java.net.URI

/** OAuth 전후 이동 경로를 서비스 내부 상대 경로로만 제한한다. */
@Component
class InternalReturnToPolicy {
    /** 외부 URL·네트워크 경로·역슬래시·제어문자가 있으면 기본 공고 목록으로 대체한다. */
    fun normalize(candidate: String?): String {
        val value = candidate?.takeIf { it.length <= MAX_LENGTH } ?: return DEFAULT_RETURN_TO
        if (!value.startsWith('/') || value.startsWith("//") || '\\' in value || value.any(Char::isISOControl)) {
            return DEFAULT_RETURN_TO
        }
        val uri = runCatching { URI(value) }.getOrNull() ?: return DEFAULT_RETURN_TO
        if (uri.isAbsolute || uri.host != null || uri.userInfo != null) {
            return DEFAULT_RETURN_TO
        }
        return value
    }

    companion object {
        const val DEFAULT_RETURN_TO = "/bids"
        const val MAX_LENGTH = 2048
    }
}
