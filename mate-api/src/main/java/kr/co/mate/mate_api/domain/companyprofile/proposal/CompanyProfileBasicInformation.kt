package kr.co.mate.mate_api.domain.companyprofile.proposal

/** 사업자등록증명과 비교·승인할 수 있는 회사 법적 기본정보 필드다. */
enum class CompanyProfileBasicInformationField {
    COMPANY_NAME,
    REPRESENTATIVE_NAME,
    OPENING_DATE,
    BASE_ADDRESS,
}

/** 회사의 분리 주소를 공백이 정리된 전체 사업장 주소 한 값으로 비교·표시한다. */
object CompanyProfileBasicInformationValuePolicy {
    /** 기본주소와 상세주소의 비어 있지 않은 부분을 합쳐 연속 공백이 없는 전체 주소를 만든다. */
    fun fullAddress(
        baseAddress: String?,
        detailAddress: String?,
    ): String? = normalizeAddress(listOfNotNull(baseAddress, detailAddress).joinToString(" "))

    /** 주소의 양끝 공백과 연속 공백만 정리해 의미 있는 원문 구성은 유지한다. */
    fun normalizeAddress(value: String?): String? =
        value
            ?.trim()
            ?.replace(WHITESPACE, " ")
            ?.takeIf(String::isNotEmpty)

    private val WHITESPACE = Regex("\\s+")
}
