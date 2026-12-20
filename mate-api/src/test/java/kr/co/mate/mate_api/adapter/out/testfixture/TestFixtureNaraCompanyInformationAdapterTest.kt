package kr.co.mate.mate_api.adapter.out.testfixture

import kr.co.mate.mate_api.adapter.out.http.nara.company.NaraCompanyInformationHttpAdapter
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyLookupResult
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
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

    private companion object {
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-20T01:00:00Z"), ZoneOffset.UTC)
    }
}
