package kr.co.mate.mate_api.application.service.testfixture

import kr.co.mate.mate_api.application.port.input.testfixture.ListTestFixtureCompaniesUseCase
import kr.co.mate.mate_api.application.port.input.testfixture.TestFixtureCompanyResult
import kr.co.mate.mate_api.application.port.input.testfixture.TestFixtureIndustryResult
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCompany
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCompanyCatalog
import kr.co.mate.mate_api.domain.testfixture.TestFixtureNaraResponse
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.springframework.stereotype.Service

/** 코드에 고정된 테스트 회사 목록을 시험하는 사람이 읽을 수 있는 결과로 바꾼다. DB나 외부 기관을 조회하지 않는다. */
@Service
@TestFixtureEnabled
class TestFixtureCompanyQueryService : ListTestFixtureCompaniesUseCase {
    override fun list(): List<TestFixtureCompanyResult> = TestFixtureCompanyCatalog.companies.map { it.toResult() }

    private fun TestFixtureCompany.toResult(): TestFixtureCompanyResult {
        val registered = nara as? TestFixtureNaraResponse.Registered
        return TestFixtureCompanyResult(
            businessNumber = businessNumber,
            title = title,
            expectedResult = expectedResult,
            representativeName = representativeName,
            openingDate = openingDate,
            businessStatus = businessStatus.name,
            naraRegistration =
                when (nara) {
                    is TestFixtureNaraResponse.Registered -> "REGISTERED"
                    TestFixtureNaraResponse.NotRegistered -> "NOT_REGISTERED"
                    TestFixtureNaraResponse.Unavailable -> "UNAVAILABLE"
                },
            companyName = registered?.companyName,
            industries = registered?.industries.orEmpty().map { TestFixtureIndustryResult(it.code, it.sourceName, it.representative) },
            hasConstructionPerformance = constructionPerformance != null,
        )
    }
}
