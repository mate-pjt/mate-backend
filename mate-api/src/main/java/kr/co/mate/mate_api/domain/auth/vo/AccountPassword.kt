package kr.co.mate.mate_api.domain.auth.vo

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** Account 가입 credential 원문을 보유하며 printable ASCII 비밀번호 정책을 검증한다. */
class AccountPassword private constructor(
    val value: String,
) {
    /** 비밀번호 원문이 로그나 예외 문자열에 노출되지 않게 한다. */
    override fun toString(): String = "AccountPassword([REDACTED])"

    companion object {
        private const val MIN_LENGTH = 8
        private const val MAX_LENGTH = 16
        private const val FIRST_PRINTABLE_ASCII = '!'
        private const val LAST_PRINTABLE_ASCII = '~'

        /** 가입과 로그인에서 공유하는 최종 Account 비밀번호 정책을 예외 없이 판정한다. */
        fun isPolicySatisfied(value: String): Boolean =
            value.length in MIN_LENGTH..MAX_LENGTH &&
                value.all { it in FIRST_PRINTABLE_ASCII..LAST_PRINTABLE_ASCII } &&
                value.any { it in 'A'..'Z' || it in 'a'..'z' } &&
                value.any { it in '0'..'9' }

        /** 변환이나 Unicode 정규화 없이 최종 Account 비밀번호 정책을 만족하는 원문만 감싼다. */
        fun of(value: String): AccountPassword {
            if (!isPolicySatisfied(value)) {
                throw MateException(
                    GlobalErrorCode.INVALID_INPUT_VALUE,
                    "비밀번호는 8~16자의 영문·숫자를 포함한 printable ASCII여야 합니다.",
                )
            }
            return AccountPassword(value)
        }
    }
}
