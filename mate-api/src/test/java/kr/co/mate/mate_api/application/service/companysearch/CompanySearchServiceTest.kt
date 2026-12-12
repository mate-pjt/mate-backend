package kr.co.mate.mate_api.application.service.companysearch

import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchQuery
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchPageQuery
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchPageReadModel
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchRowReadModel
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchType
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class CompanySearchServiceTest {
    private val port = RecordingCompanySearchQueryPort()
    private val service = CompanySearchService(port)

    @Test
    fun `formatted business number is normalized to exact ten digits`() {
        service.search(CompanySearchQuery(" 305-81-78663 ", 0, 20))

        assertThat(port.lastPageQuery)
            .isEqualTo(CompanySearchPageQuery("3058178663", CompanySearchType.BUSINESS_NUMBER, 0, 20))
    }

    @Test
    fun `business number like input with a wrong digit count is rejected`() {
        val error =
            assertThrows<MateException> {
                service.search(CompanySearchQuery("305-81-7866", 0, 20))
            }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(port.lastPageQuery).isNull()
    }

    @Test
    fun `invalid pagination and one letter company names are rejected before persistence`() {
        val pageError =
            assertThrows<MateException> {
                service.search(CompanySearchQuery("메이트", -1, 20))
            }
        val nameError =
            assertThrows<MateException> {
                service.search(CompanySearchQuery("메", 0, 20))
            }

        assertThat(pageError.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(nameError.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(port.lastPageQuery).isNull()
    }

    @Test
    fun `company name containing numbers and symbols remains a name search`() {
        service.search(CompanySearchQuery("123메이트-상사", 0, 20))

        assertThat(port.lastPageQuery)
            .isEqualTo(CompanySearchPageQuery("123메이트-상사", CompanySearchType.COMPANY_NAME, 0, 20))
    }

    @Test
    fun `search maps only public company fields and preserves page metadata`() {
        port.nextResult =
            CompanySearchPageReadModel(
                listOf(
                    CompanySearchRowReadModel(
                        7L,
                        "메이트 건설",
                        "3058178663",
                        "서울특별시",
                        CompanyVerificationStatus.VERIFIED,
                        maskedRepresentativeName = "김*찬",
                    ),
                ),
                51L,
            )

        val result = service.search(CompanySearchQuery("메이트", 1, 20))

        assertThat(result.content.single().companyId).isEqualTo(7L)
        assertThat(result.content.single().companyName).isEqualTo("메이트 건설")
        assertThat(result.content.single().businessNumber).isEqualTo("3058178663")
        assertThat(result.content.single().baseAddress).isEqualTo("서울특별시")
        assertThat(result.content.single().verificationStatus).isEqualTo(CompanyVerificationStatus.VERIFIED)
        assertThat(result.content.single().maskedRepresentativeName).isEqualTo("김*찬")
        assertThat(result.page).isEqualTo(1)
        assertThat(result.totalElements).isEqualTo(51L)
    }

    private class RecordingCompanySearchQueryPort : CompanySearchQueryPort {
        var lastPageQuery: CompanySearchPageQuery? = null
        var nextResult: CompanySearchPageReadModel = CompanySearchPageReadModel(emptyList(), 0L)

        override fun findPage(query: CompanySearchPageQuery): CompanySearchPageReadModel {
            lastPageQuery = query
            return nextResult
        }

        override fun findActiveById(companyId: Long): CompanySearchRowReadModel? = null
    }
}
