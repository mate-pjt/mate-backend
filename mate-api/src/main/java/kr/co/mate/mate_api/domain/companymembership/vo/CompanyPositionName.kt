package kr.co.mate.mate_api.domain.companymembership.vo

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 회사 직급 이름을 공백·길이·예약어 규칙에 맞게 정규화해 보존한다. */
@JvmInline
value class CompanyPositionName private constructor(
    val value: String,
) {
    companion object {
        const val REPRESENTATIVE_NAME = "대표자"
        const val LEGACY_UNSPECIFIED_NAME = "직급 미지정"
        private const val MAX_LENGTH = 30

        /** 사용자가 만드는 일반 직급 이름을 검증하며 대표자 예약 이름은 거부한다. */
        fun custom(raw: String): CompanyPositionName {
            val normalized = normalize(raw)
            if (normalized == REPRESENTATIVE_NAME) {
                throw invalidName("대표자는 일반 직급 이름으로 사용할 수 없습니다.")
            }
            return CompanyPositionName(normalized)
        }

        /** 회사별로 하나만 존재하는 시스템 대표자 직급 이름을 반환한다. */
        fun representative(): CompanyPositionName = CompanyPositionName(REPRESENTATIVE_NAME)

        private fun normalize(raw: String): String {
            val normalized = raw.trim()
            if (normalized.isEmpty() || normalized.length > MAX_LENGTH || normalized.any(Char::isISOControl)) {
                throw invalidName("직급 이름은 제어 문자 없이 1자 이상 30자 이하여야 합니다.")
            }
            return normalized
        }

        private fun invalidName(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }
}
