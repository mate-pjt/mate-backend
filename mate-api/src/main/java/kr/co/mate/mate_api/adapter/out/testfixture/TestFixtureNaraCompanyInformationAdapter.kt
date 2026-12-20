package kr.co.mate.mate_api.adapter.out.testfixture

import kr.co.mate.mate_api.adapter.out.http.nara.company.NaraCompanyInformationHttpAdapter
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyInformationPort
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyLookupResult
import kr.co.mate.mate_api.application.port.out.businessverification.NaraRegisteredIndustry
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCompanyCatalog
import kr.co.mate.mate_api.domain.testfixture.TestFixtureNaraResponse
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 테스트 서버에서 테스트 사업자번호의 나라장터 조회만 정해 둔 결과로 바꾸는 adapter다.
 *
 * 나라장터 조회 경계를 쓰는 모든 곳(번호 연결 보강, 사업자등록증명 공식 확인)이 이 bean을 받도록 우선 bean으로 등록한다.
 * 테스트 회사 목록에 없는 번호는 실제 나라장터 HTTP adapter에 그대로 넘긴다.
 */
@Primary
@Component
@TestFixtureEnabled
class TestFixtureNaraCompanyInformationAdapter(
    private val delegate: NaraCompanyInformationHttpAdapter,
    private val clock: Clock,
) : NaraCompanyInformationPort {
    override fun findByBusinessNumber(businessNumber: String): NaraCompanyLookupResult {
        val fixture = TestFixtureCompanyCatalog.find(businessNumber) ?: return delegate.findByBusinessNumber(businessNumber)
        val checkedAt = OffsetDateTime.now(clock)
        return when (val nara = fixture.nara) {
            is TestFixtureNaraResponse.Registered ->
                NaraCompanyLookupResult.Registered(
                    checkedAt = checkedAt,
                    companyName = nara.companyName,
                    representativeName = nara.representativeName,
                    baseAddress = nara.baseAddress,
                    detailAddress = nara.detailAddress,
                    telephoneNumber = nara.telephoneNumber,
                    industries =
                        nara.industries.mapIndexed { index, industry ->
                            NaraRegisteredIndustry(
                                registrationOrder = index + 1,
                                code = industry.code,
                                sourceName = industry.sourceName,
                                representative = industry.representative,
                            )
                        },
                )
            TestFixtureNaraResponse.NotRegistered -> NaraCompanyLookupResult.NotRegistered(checkedAt)
            TestFixtureNaraResponse.Unavailable ->
                throw OfficialBusinessVerificationException(BusinessVerificationFailureCategory.NARA_UNAVAILABLE)
        }
    }
}
