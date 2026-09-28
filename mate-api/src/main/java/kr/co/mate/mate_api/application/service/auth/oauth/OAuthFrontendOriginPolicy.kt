package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** OAuth 복귀 주소를 설정된 프론트 허용 목록으로 제한한다. */
@Component
class OAuthFrontendOriginPolicy(
    private val properties: AuthenticationHttpProperties,
) {
    /**
     * 허용 목록과 정확히 일치하는 프론트 복귀 주소인지 검사한다.
     * @param candidate 로그인 시작 요청에서 전달한 프론트 복귀 주소
     * @throws MateException 허용하지 않은 주소이면 OAUTH_REQUEST_INVALID로 거절한다.
     */
    fun validate(candidate: String) {
        if (candidate !in properties.allowedFrontendOrigins) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }
    }

    /**
     * 로그인 완료와 가입 조회·완료 요청이 현재 허용된 시작 프론트에서 왔는지 검사한다.
     * @param requestOrigin 로그인 또는 가입 요청의 단일 Origin
     * @param returnOrigin 로그인 시작 시 검증해 DB에 저장한 Origin
     * @throws MateException 허용 목록에서 제거되었거나 다른 프론트이면 INVALID_REQUEST_ORIGIN
     */
    fun validateCompletionOrigin(
        requestOrigin: String,
        returnOrigin: String,
    ) {
        if (requestOrigin !in properties.allowedFrontendOrigins || requestOrigin != returnOrigin) {
            throw MateException(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
        }
    }
}
