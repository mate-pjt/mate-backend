package kr.co.mate.mate_api.adapter.out.testfixture

import kr.co.mate.mate_api.adapter.out.http.nara.company.NaraCompanyInformationHttpAdapter
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyInformationPort
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyLookupResult
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryProviderFailureCategory
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class TestFixtureNaraCompanyInformationAdapterTest {
    private val delegate = mock(NaraCompanyInformationHttpAdapter::class.java)
    private val adapter = TestFixtureNaraCompanyInformationAdapter(delegate, CLOCK)

    @Test
    fun `나라장터 등록 시나리오는 회사 정보와 업종을 등록 순서대로 돌려준다`() {
        val result = adapter.findByBusinessNumber("0000000015") as NaraCompanyLookupResult.Registered

        assertThat(result.checkedAt).isEqualTo(OffsetDateTime.now(CLOCK))
        assertThat(result.companyName).isEqualTo("테스트건설A 주식회사")
        assertThat(result.industries.map { Triple(it.registrationOrder, it.code, it.representative) })
            .containsExactly(Triple(1, "0003", true), Triple(2, "0001", false), Triple(3, "0005", false))
        verifyNoInteractions(delegate)
    }

    @Test
    fun `나라장터 미등록 시나리오는 정상 결과인 미등록으로 돌려준다`() {
        assertThat(adapter.findByBusinessNumber("0000000048")).isInstanceOf(NaraCompanyLookupResult.NotRegistered::class.java)
    }

    @Test
    fun `나라장터 장애 시나리오는 실제 장애와 같은 분류로 실패한다`() {
        assertThatThrownBy { adapter.findByBusinessNumber("0000000091") }
            .isInstanceOfSatisfying(OfficialBusinessVerificationException::class.java) {
                assertThat(it.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NARA_UNAVAILABLE)
            }
    }

    @Test
    fun `테스트 번호가 아니면 실제 나라장터 adapter에 그대로 맡긴다`() {
        val real = NaraCompanyLookupResult.NotRegistered(OffsetDateTime.now(CLOCK))
        `when`(delegate.findByBusinessNumber("1234567891")).thenReturn(real)

        assertThat(adapter.findByBusinessNumber("1234567891")).isSameAs(real)
        verify(delegate).findByBusinessNumber("1234567891")
    }

    @Test
    fun `가입 정보 수집용 기본정보 조회도 시나리오 값을 돌려준다`() {
        val found = adapter.findBasicByBusinessNumber("0000000015") as NaraCompanyBasicInformationLookupResult.Found

        assertThat(found.companyName).isEqualTo("테스트건설A 주식회사")
        assertThat(adapter.findBasicByBusinessNumber("0000000048"))
            .isInstanceOf(NaraCompanyBasicInformationLookupResult.NotRegistered::class.java)
        assertThat((adapter.findBasicByBusinessNumber("0000000091") as NaraCompanyBasicInformationLookupResult.ProviderFailure).category)
            .isEqualTo(NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_UNAVAILABLE)
        verifyNoInteractions(delegate)
    }

    @Test
    fun `가입 정보 수집용 업종 조회도 시나리오 업종을 등록 순서대로 돌려준다`() {
        val found = adapter.findAllByBusinessNumber("0000000015") as NaraRegisteredIndustryLookupResult.Found

        assertThat(found.rows.map { Triple(it.registrationOrder, it.code, it.representative) })
            .containsExactly(Triple(1, "0003", true), Triple(2, "0001", false), Triple(3, "0005", false))
        assertThat(adapter.findAllByBusinessNumber("0000000048")).isInstanceOf(NaraRegisteredIndustryLookupResult.NoData::class.java)
        assertThat(adapter.findAllByBusinessNumber("0000000091"))
            .isInstanceOf(NaraRegisteredIndustryLookupResult.ProviderFailure::class.java)
        verifyNoInteractions(delegate)
    }

    @Test
    fun `나라장터 조회 경계 세 가지를 모두 이 adapter가 우선 받는다`() {
        ApplicationContextRunner()
            .withPropertyValues("mate.test-fixtures.enabled=true")
            .withInitializer { it.environment.setActiveProfiles("dev") }
            .withBean(NaraCompanyInformationHttpAdapter::class.java, { delegate })
            .withBean(Clock::class.java, { CLOCK })
            .withUserConfiguration(TestFixtureNaraCompanyInformationAdapter::class.java)
            .run { context ->
                for (port in listOf(
                    NaraCompanyInformationPort::class.java,
                    NaraCompanyBasicInformationLookupPort::class.java,
                    NaraRegisteredIndustryLookupPort::class.java,
                )) {
                    assertThat(context.getBean(port)).isInstanceOf(TestFixtureNaraCompanyInformationAdapter::class.java)
                }
            }
    }

    private companion object {
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-20T01:00:00Z"), ZoneOffset.UTC)
    }
}
