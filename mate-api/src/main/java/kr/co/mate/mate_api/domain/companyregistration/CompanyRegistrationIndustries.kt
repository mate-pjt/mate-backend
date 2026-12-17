package kr.co.mate.mate_api.domain.companyregistration

import kr.co.mate.mate_api.domain.companyprofile.CompanyBasicInformationEdit
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 회사 등록·인증 때 선택한 업종과 그중 하나인 주력 업종이다. 목록 순서는 등록 결과에 영향을 주지 않는다. */
class CompanyRegistrationIndustries private constructor(
    val primaryCode: String,
    val codes: List<String>,
) {
    /** @return 전체 선택과 주력 변경을 구별하는 고정 순서의 멱등 비교 값 */
    fun digestValues(): List<String> = listOf("registered-industries:v1", primaryCode) + codes

    companion object {
        /**
         * 회사 정보 직접 편집과 같은 기준으로 입력을 정리한다.
         *
         * @param primaryCode 사용자가 확정한 주력 업종
         * @param codes 이번에 선택한 업종. 공백 제거 후 중복과 빈 항목은 거절한다.
         * @return 회사 등록·인증 때의 업종 선택. 두 값이 모두 없으면 기존 등록 절차를 적용한다.
         * @throws MateException 개수, 코드, 주력 포함 조건이 맞지 않으면 공통 입력 오류
         */
        fun of(
            primaryCode: String?,
            codes: List<String?>?,
        ): CompanyRegistrationIndustries? {
            if (primaryCode == null && codes == null) return null
            if (codes == null || codes.size !in 1..CompanyBasicInformationEdit.MAX_INDUSTRY_CODES) invalid()
            val normalized = codes.map { it?.trim()?.takeIf { code -> code.length in 1..20 } ?: invalid() }
            val primary = primaryCode?.trim() ?: invalid()
            if (normalized.distinct().size != normalized.size || primary !in normalized) invalid()
            return CompanyRegistrationIndustries(primary, normalized.sorted())
        }

        private fun invalid(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
    }
}
