package kr.co.mate.mate_api.domain.companyprofile

import java.time.LocalDate

/**
 * 마이페이지에서 회사 구성원이 한 번에 저장하는 기본 정보(주력 업종·주소·개업일)의 검증된 값이다.
 *
 * 주력 업종은 1개 이상이고 그중 정확히 하나가 대표다. 대표를 목록과 별도 값으로 두어
 * 대표가 없거나 둘인 상태를 만들 수 없게 한다. 회사명·대표자명·사업자등록번호처럼
 * 증명서로 확인한 공식 정보는 이 값에 포함하지 않는다.
 */
class CompanyBasicInformationEdit private constructor(
    /** 회사가 보유한 업종 코드. 요청 순서를 유지하며 중복은 없다. */
    val industryCodes: List<String>,
    /** [industryCodes] 안에 있는 대표 업종 코드. */
    val primaryIndustryCode: String,
    /** 전체 주소. null이면 회사 주소를 비운다. */
    val address: CompanyBasicInformationAddress?,
    /** 사업자 개업일. null이면 모르는 상태로 비운다. 모르는 월·일을 임의로 채우지 않도록 날짜 전체만 받는다. */
    val openingDate: LocalDate?,
) {
    override fun toString(): String = "CompanyBasicInformationEdit(industryCount=${industryCodes.size}, values=[REDACTED])"

    companion object {
        private const val MAX_INDUSTRY_CODE_LENGTH = 20

        /** 내 공고 필터의 업종 상한(PersonalBidNoticeFilter.MAX_INDUSTRY_CODES)과 같은 기준이다. */
        const val MAX_INDUSTRY_CODES = 100
        private val MIN_OPENING_DATE: LocalDate = LocalDate.of(1900, 1, 1)

        /**
         * 화면에서 받은 원래 값을 정리하고 저장 가능한지 확인한다.
         *
         * 업종 코드는 앞뒤 공백을 제거한다. 빈 목록, 100개 초과, 빈 코드, 중복 코드, 목록에 없는 대표 코드는 거절한다.
         * 주소는 각 값의 공백을 정리하고 빈 값은 null로 바꾼 뒤, 모든 값이 비면 주소 없음으로 본다.
         * 개업일은 1900-01-01부터 [today]까지만 허용한다.
         *
         * @param rawIndustryCodes 화면에서 고른 보유 업종 코드 목록
         * @param rawPrimaryIndustryCode 화면에서 대표로 고른 업종 코드
         * @param rawAddress 화면 주소 입력. null이면 주소를 비운다
         * @param openingDate 화면에서 고른 개업일. null이면 비운다
         * @param today 미래 개업일을 막는 기준 날짜(서버 시계 기준)
         * @return 저장 계층에 그대로 넘길 수 있는 정리된 값
         * @throws IllegalArgumentException 입력이 위 규칙을 어기면 원래 값을 담지 않은 한국어 설명과 함께 던진다
         */
        fun of(
            rawIndustryCodes: List<String>,
            rawPrimaryIndustryCode: String,
            rawAddress: CompanyBasicInformationAddress?,
            openingDate: LocalDate?,
            today: LocalDate,
        ): CompanyBasicInformationEdit {
            val industryCodes = rawIndustryCodes.map(String::trim)
            require(industryCodes.isNotEmpty()) { "주력 업종을 1개 이상 선택해야 합니다." }
            require(industryCodes.size <= MAX_INDUSTRY_CODES) { "업종은 최대 ${MAX_INDUSTRY_CODES}개까지 선택할 수 있습니다." }
            require(industryCodes.none(String::isEmpty)) { "빈 업종 코드는 저장할 수 없습니다." }
            require(industryCodes.all { it.length <= MAX_INDUSTRY_CODE_LENGTH }) { "업종 코드는 20자 이하여야 합니다." }
            require(industryCodes.toSet().size == industryCodes.size) { "같은 업종을 두 번 선택할 수 없습니다." }
            val primaryIndustryCode = rawPrimaryIndustryCode.trim()
            require(primaryIndustryCode in industryCodes) { "대표 업종은 선택한 업종 중 하나여야 합니다." }
            if (openingDate != null) {
                require(!openingDate.isBefore(MIN_OPENING_DATE)) { "개업일은 1900년 1월 1일 이후여야 합니다." }
                require(!openingDate.isAfter(today)) { "개업일은 오늘 이후일 수 없습니다." }
            }
            return CompanyBasicInformationEdit(industryCodes, primaryIndustryCode, rawAddress?.normalized(), openingDate)
        }
    }
}

/**
 * 회사 주소의 우편번호·기본 주소·상세 주소다. 시·구로 줄이지 않고 입력한 전체 주소를 그대로 보존한다.
 * 기본 주소 없이 우편번호나 상세 주소만 저장할 수는 없다.
 */
data class CompanyBasicInformationAddress(
    val zipCode: String?,
    val baseAddress: String?,
    val detailAddress: String?,
) {
    /**
     * 각 값의 앞뒤 공백을 제거하고 빈 값을 null로 바꾼다.
     *
     * @return 세 값이 모두 비면 null(주소 없음), 아니면 길이와 기본 주소 필수 규칙을 통과한 주소
     * @throws IllegalArgumentException 기본 주소가 없거나 저장 길이를 넘으면 던진다
     */
    fun normalized(): CompanyBasicInformationAddress? {
        val zip = zipCode.blankToNull()
        val base = baseAddress.blankToNull()
        val detail = detailAddress.blankToNull()
        if (zip == null && base == null && detail == null) return null
        require(base != null) { "기본 주소를 입력해야 합니다." }
        require(zip == null || zip.length <= MAX_ZIP_CODE_LENGTH) { "우편번호는 10자 이하여야 합니다." }
        require(base.length <= MAX_ADDRESS_LENGTH) { "기본 주소는 500자 이하여야 합니다." }
        require(detail == null || detail.length <= MAX_ADDRESS_LENGTH) { "상세 주소는 500자 이하여야 합니다." }
        return CompanyBasicInformationAddress(zip, base, detail)
    }

    override fun toString(): String = "CompanyBasicInformationAddress(values=[REDACTED])"

    private fun String?.blankToNull(): String? = this?.trim()?.takeIf(String::isNotEmpty)

    private companion object {
        const val MAX_ZIP_CODE_LENGTH = 10
        const val MAX_ADDRESS_LENGTH = 500
    }
}
