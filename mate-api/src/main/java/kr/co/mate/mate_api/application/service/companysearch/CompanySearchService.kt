package kr.co.mate.mate_api.application.service.companysearch

import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchPageResult
import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchQuery
import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchResult
import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchUseCase
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchPageQuery
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 회사 검색 입력을 이름 부분 검색 또는 사업자번호 정확 검색으로 정규화한다. */
@Service
@Transactional(readOnly = true)
class CompanySearchService(
    private val queryPort: CompanySearchQueryPort,
) : CompanySearchUseCase {
    /** 공개 가능한 회사 page만 조회하며 검색 방식과 안정 정렬은 persistence query에 명시한다. */
    override fun search(query: CompanySearchQuery): CompanySearchPageResult {
        requirePage(query.page, query.size)
        val value = query.query.trim()
        val (searchValue, type) = classify(value)
        val pageQuery = CompanySearchPageQuery(searchValue, type, query.page, query.size)
        val result = queryPort.findPage(pageQuery)
        return CompanySearchPageResult(
            content =
                result.content.map { row ->
                    CompanySearchResult(
                        row.companyId,
                        row.companyName,
                        row.businessNumber,
                        row.baseAddress,
                        row.verificationStatus,
                        row.maskedRepresentativeName,
                    )
                },
            page = query.page,
            size = query.size,
            totalElements = result.totalElements,
        )
    }

    private fun classify(value: String): Pair<String, CompanySearchType> {
        val businessNumberLike = value.isNotEmpty() && value.all { it in '0'..'9' || it == '-' || it.isWhitespace() }
        if (businessNumberLike) {
            val digits = value.filter { it in '0'..'9' }
            if (digits.length != BUSINESS_NUMBER_LENGTH) {
                invalidInput("사업자등록번호는 숫자 10자리여야 합니다.")
            }
            return digits to CompanySearchType.BUSINESS_NUMBER
        }
        if (value.length < MIN_COMPANY_NAME_LENGTH) invalidInput("회사명은 두 글자 이상이어야 합니다.")
        return value to CompanySearchType.COMPANY_NAME
    }

    private fun requirePage(
        page: Int,
        size: Int,
    ) {
        if (page < 0 || size !in 1..MAX_PAGE_SIZE) invalidInput("page와 size가 허용 범위를 벗어났습니다.")
    }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private companion object {
        const val BUSINESS_NUMBER_LENGTH = 10
        const val MIN_COMPANY_NAME_LENGTH = 2
        const val MAX_PAGE_SIZE = 50
    }
}
