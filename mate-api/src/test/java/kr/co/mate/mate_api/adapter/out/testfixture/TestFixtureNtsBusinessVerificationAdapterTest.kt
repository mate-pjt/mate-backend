package kr.co.mate.mate_api.adapter.out.testfixture

import kr.co.mate.mate_api.adapter.out.http.nts.NtsBusinessVerificationHttpAdapter
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessStatusResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class TestFixtureNtsBusinessVerificationAdapterTest {
    private val delegate = mock(NtsBusinessVerificationHttpAdapter::class.java)
    private val adapter = TestFixtureNtsBusinessVerificationAdapter(delegate, CLOCK)

    @Test
    fun `등록된 대표자명과 개업일이 모두 같으면 진위 일치로 답한다`() {
        val result = adapter.validate(NtsBusinessValidationCommand("0000000015", "20150302", "김테스트"))

        assertThat(result.validCode).isEqualTo("01")
        verifyNoInteractions(delegate)
    }

    @Test
    fun `대표자명이나 개업일이 다르면 진위 불일치로 답한다`() {
        assertThat(adapter.validate(NtsBusinessValidationCommand("0000000015", "20150302", "김다름")).validCode).isEqualTo("02")
        assertThat(adapter.validate(NtsBusinessValidationCommand("0000000015", "20150303", "김테스트")).validCode).isEqualTo("02")
    }

    @Test
    fun `상태 조회는 시나리오의 계속·휴업·폐업 코드를 돌려준다`() {
        assertThat(adapter.findStatus("0000000015").statusCode).isEqualTo("01")
        assertThat(adapter.findStatus("0000000072").statusCode).isEqualTo("02")
        assertThat(adapter.findStatus("0000000086").statusCode).isEqualTo("03")
    }

    @Test
    fun `국세청 장애 시나리오는 상태 조회와 진위확인 모두 일시 장애로 실패한다`() {
        assertThatThrownBy { adapter.findStatus("0000000107") }
            .isInstanceOfSatisfying(OfficialBusinessVerificationException::class.java) {
                assertThat(it.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NTS_UNAVAILABLE)
            }
        assertThatThrownBy { adapter.validate(NtsBusinessValidationCommand("0000000107", "20170808", "임테스트")) }
            .isInstanceOf(OfficialBusinessVerificationException::class.java)
    }

    @Test
    fun `테스트 번호가 아니면 실제 국세청 adapter에 그대로 맡긴다`() {
        val real = NtsBusinessStatusResult("01", OffsetDateTime.now(CLOCK))
        `when`(delegate.findStatus("1234567891")).thenReturn(real)

        assertThat(adapter.findStatus("1234567891")).isSameAs(real)
    }

    private companion object {
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-20T01:00:00Z"), ZoneOffset.UTC)
    }
}
