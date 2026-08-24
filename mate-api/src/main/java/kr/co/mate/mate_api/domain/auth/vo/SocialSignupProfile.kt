package kr.co.mate.mate_api.domain.auth.vo

import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.LocalDate

/** 소셜 가입 완료에서 사용자가 확정한 필수 이름과 선택 프로필을 검증한 값이다. */
class SocialSignupProfile private constructor(
    val name: String,
    val birthDate: LocalDate?,
    val mobilePhone: PhoneNumber?,
) {
    companion object {
        private const val MAX_NAME_LENGTH = 50
        private val MIN_BIRTH_DATE: LocalDate = LocalDate.of(1900, 1, 1)

        /** 이름·생년월일·기존 전화번호 규칙을 한 경계에서 정규화한다. */
        fun of(
            rawName: String,
            birthDate: LocalDate?,
            rawMobilePhone: String?,
            today: LocalDate,
        ): SocialSignupProfile {
            val name = rawName.trim()
            if (name.isEmpty() || name.length > MAX_NAME_LENGTH || name.any(Char::isISOControl)) {
                throw invalidInput("이름은 제어문자 없이 1자 이상 50자 이하여야 합니다.")
            }
            if (birthDate != null && (birthDate < MIN_BIRTH_DATE || birthDate > today)) {
                throw invalidInput("생년월일은 1900년 1월 1일부터 오늘까지 입력할 수 있습니다.")
            }
            val mobilePhone = rawMobilePhone?.takeUnless(String::isBlank)?.let(PhoneNumber::of)
            return SocialSignupProfile(name, birthDate, mobilePhone)
        }

        /** 사용자 프로필 입력 오류를 공통 400 계약으로 변환한다. */
        private fun invalidInput(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }
}
