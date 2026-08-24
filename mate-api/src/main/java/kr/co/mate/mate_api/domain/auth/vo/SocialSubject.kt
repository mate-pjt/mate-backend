package kr.co.mate.mate_api.domain.auth.vo

import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 외부 인증 제공자가 계정마다 발급하고 이메일 변경과 무관하게 유지하는 subject다. */
@JvmInline
value class SocialSubject private constructor(
    val value: String,
) {
    companion object {
        private const val MAX_LENGTH = 255

        /** 외부 claim의 공백과 저장 길이를 검증하되 값 자체는 변경하지 않는다. */
        fun of(value: String): SocialSubject {
            if (value.isBlank() || value.length > MAX_LENGTH || value != value.trim()) {
                throw MateException(AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID)
            }
            return SocialSubject(value)
        }
    }
}
