package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.util.MultiValueMap
import java.util.UUID

/**
 * query의 시도 ID를 쿠키 이름과 동일한 소문자 표준 UUID로 제한한다.
 * @param query flowId를 정확히 하나 포함해야 하는 브라우저 요청 query
 * @return 조회하거나 완료할 로그인 시도의 ID
 * @throws MateException 누락·중복·축약·대문자 또는 잘못된 UUID이면 OAUTH_REQUEST_INVALID
 */
internal fun readOAuthFlowId(query: MultiValueMap<String, String>): UUID {
    val raw = query["flowId"]?.singleOrNull() ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
    val parsed = runCatching { UUID.fromString(raw) }.getOrNull()
    if (parsed == null || parsed.toString() != raw) throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
    return parsed
}
