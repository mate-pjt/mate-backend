package kr.co.mate.mate_api.application.port.out.companyprofile

import java.time.OffsetDateTime

/** 가입 중 사업자번호와 정확히 일치하는 나라장터 회사 기본정보만 조회하는 외부 경계다. */
fun interface NaraCompanyBasicInformationLookupPort {
    /** 업종 조회 성공 여부와 분리해 회사명·대표자·주소·전화번호 확인 결과를 반환한다. */
    fun findBasicByBusinessNumber(businessNumber: String): NaraCompanyBasicInformationLookupResult
}

/** 회사 기본정보의 정상 미등록과 외부 실패를 구분하고 원문 응답은 노출하지 않는다. */
sealed interface NaraCompanyBasicInformationLookupResult {
    val checkedAt: OffsetDateTime

    class Found(
        override val checkedAt: OffsetDateTime,
        val companyName: String?,
        val representativeName: String?,
        val baseAddress: String?,
        val detailAddress: String?,
        val telephoneNumber: String?,
    ) : NaraCompanyBasicInformationLookupResult {
        init {
            listOf(companyName, representativeName, baseAddress, detailAddress, telephoneNumber).forEach {
                require(it == null || it.isNotBlank()) { "NARA company basic information must not contain blank values" }
            }
        }

        override fun toString(): String = "NaraCompanyBasicInformationLookupResult.Found(checkedAt=$checkedAt, values=[REDACTED])"
    }

    data class NotRegistered(
        override val checkedAt: OffsetDateTime,
    ) : NaraCompanyBasicInformationLookupResult

    data class ProviderFailure(
        override val checkedAt: OffsetDateTime,
        val category: NaraRegisteredIndustryProviderFailureCategory,
    ) : NaraCompanyBasicInformationLookupResult
}
