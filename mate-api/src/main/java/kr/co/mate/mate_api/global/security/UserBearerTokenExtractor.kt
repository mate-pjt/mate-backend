package kr.co.mate.mate_api.global.security

/** HTTP와 STOMP가 동일한 단일 Authorization Bearer 계약을 사용하게 하는 보안 parser다. */
object UserBearerTokenExtractor {
    /**
     * Authorization 값이 정확히 하나이고 대소문자 무관 Bearer scheme과 비어 있지 않은 token이면 원문 token을 반환한다.
     *
     * @param authorizationHeaders transport에서 수집한 Authorization header 값 전체
     * @return 인증에 사용할 token 원문. 누락·중복·쉼표 결합·다른 scheme·공백 token이면 null
     */
    fun extract(authorizationHeaders: List<String>): String? {
        val value = authorizationHeaders.singleOrNull() ?: return null
        if (value.contains(',')) return null
        val match = BEARER_PATTERN.matchEntire(value) ?: return null
        return match.groupValues[1].takeIf(String::isNotBlank)
    }

    private val BEARER_PATTERN = Regex("^Bearer +([^\\s,]+)$", RegexOption.IGNORE_CASE)
}
