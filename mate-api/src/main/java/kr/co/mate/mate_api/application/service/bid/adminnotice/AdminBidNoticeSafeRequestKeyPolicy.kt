package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** canonical request key만 원문 그대로 반환하고 의심 값은 응답 전에 거부한다. */
@Component
class AdminBidNoticeSafeRequestKeyPolicy {
    fun requireSafe(requestKey: String): String {
        if (requestKey.isBlank() || requestKey.length > MAX_LENGTH || requestKey.any(Char::isISOControl)) {
            unsafeRequestKey()
        }
        if (URL_PATTERN.containsMatchIn(requestKey) ||
            CREDENTIAL_ASSIGNMENT_PATTERN.containsMatchIn(requestKey) ||
            BEARER_PATTERN.containsMatchIn(requestKey)
        ) {
            unsafeRequestKey()
        }
        return requestKey
    }

    private fun unsafeRequestKey(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "source trace requestKey 안전 계약을 위반했습니다.")

    private companion object {
        const val MAX_LENGTH = 250
        val URL_PATTERN = Regex("(?i)(?:[a-z][a-z0-9+.-]*://|www\\.)")
        val CREDENTIAL_ASSIGNMENT_PATTERN =
            Regex("(?i)(?:service[_-]?key|authorization|password|passwd|token)\\s*[:=]")
        val BEARER_PATTERN = Regex("(?i)\\bbearer\\s+[a-z0-9._~-]+")
    }
}
