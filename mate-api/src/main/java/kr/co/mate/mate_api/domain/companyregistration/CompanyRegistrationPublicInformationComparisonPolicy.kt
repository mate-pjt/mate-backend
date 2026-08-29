package kr.co.mate.mate_api.domain.companyregistration

import java.text.Normalizer

private val WHITESPACE = Regex("[\\p{Z}\\s]+")

/** 증명서 기본정보와 나라장터 공개값을 제한된 문자열 정규화만 적용해 안내용 차이로 비교한다. */
class CompanyRegistrationPublicInformationComparisonPolicy {
    /** 비교 가능한 나라장터 값만 Boolean으로 만들고 둘 다 없으면 비교 결과 자체를 만들지 않는다. */
    fun compare(
        certificateCompanyName: String,
        certificateBusinessAddress: String,
        publicCompanyName: String?,
        publicBusinessAddress: String?,
    ): CompanyRegistrationPublicInformationComparison? {
        val companyNameDiffers = publicCompanyName?.let { normalize(it) != normalize(certificateCompanyName) }
        val businessAddressDiffers = publicBusinessAddress?.let { normalize(it) != normalize(certificateBusinessAddress) }
        if (companyNameDiffers == null && businessAddressDiffers == null) return null
        return CompanyRegistrationPublicInformationComparison(companyNameDiffers, businessAddressDiffers)
    }

    private fun normalize(value: String): String = WHITESPACE.replace(Normalizer.normalize(value, Normalizer.Form.NFC).trim(), " ")
}

/** 나라장터 값이 있을 때만 계산한 회사명·전체 사업장 주소 차이 여부다. */
data class CompanyRegistrationPublicInformationComparison(
    val companyNameDiffers: Boolean?,
    val businessAddressDiffers: Boolean?,
) {
    init {
        require(companyNameDiffers != null || businessAddressDiffers != null) {
            "At least one public company information comparison is required"
        }
    }
}
