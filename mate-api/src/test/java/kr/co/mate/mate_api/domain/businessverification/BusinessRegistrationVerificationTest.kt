package kr.co.mate.mate_api.domain.businessverification

import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationCommand
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.OffsetDateTime

class BusinessRegistrationVerificationTest {
    @Test
    fun `공식 검증 자동 재시도는 5초 10초 15초 뒤 총 네 번으로 제한한다`() {
        assertThat(BusinessVerificationRetryPolicy.nextAttemptAt(1, NOW)).isEqualTo(NOW.plusSeconds(5))
        assertThat(BusinessVerificationRetryPolicy.nextAttemptAt(2, NOW)).isEqualTo(NOW.plusSeconds(10))
        assertThat(BusinessVerificationRetryPolicy.nextAttemptAt(3, NOW)).isEqualTo(NOW.plusSeconds(15))
        assertThat(BusinessVerificationRetryPolicy.nextAttemptAt(4, NOW)).isNull()
        assertThat(BusinessVerificationManualRetryPolicy.RETENTION_DURATION).isEqualTo(Duration.ofHours(24))
        assertThatThrownBy { BusinessVerificationRetryPolicy.nextAttemptAt(0, NOW) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `NTS 공식 code만 진위와 사업 상태로 정규화한다`() {
        assertThat(NtsValidationEvidence("01", NOW).status).isEqualTo(NtsAuthenticityStatus.MATCHED)
        assertThat(NtsValidationEvidence("02", NOW).status).isEqualTo(NtsAuthenticityStatus.MISMATCHED)
        assertThat(NtsBusinessStatusEvidence("01", NOW).status).isEqualTo(NtsBusinessStatus.ACTIVE)
        assertThat(NtsBusinessStatusEvidence("02", NOW).status).isEqualTo(NtsBusinessStatus.SUSPENDED)
        assertThat(NtsBusinessStatusEvidence("03", NOW).status).isEqualTo(NtsBusinessStatus.CLOSED)
        assertThatThrownBy { NtsValidationEvidence("03", NOW) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { NtsBusinessStatusEvidence("04", NOW) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `나라장터 업종명 누락은 code 매핑 후보를 거부하지 않는다`() {
        val candidate = NaraIndustryCandidate(1, " 1440 ", "   ", true)

        assertThat(candidate.industryCode).isEqualTo("1440")
        assertThat(candidate.industryName).isNull()
        assertThat(candidate.representative).isTrue()
    }

    @Test
    fun `나라장터 미등록 결과에는 제안값이나 업종을 둘 수 없다`() {
        assertThatThrownBy {
            NaraCompanyProposal(
                lookupStatus = NaraCompanyLookupStatus.NOT_REGISTERED,
                checkedAt = NOW,
                companyName = "회사",
                representativeName = null,
                baseAddress = null,
                detailAddress = null,
                telephoneNumber = null,
                industries = emptyList(),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `공식 API 요청 모델은 국세청 입력값을 문자열로 노출하지 않는다`() {
        val command = NtsBusinessValidationCommand("1234567891", "20200101", "테스트대표")

        assertThat(command.toString()).doesNotContain("1234567891", "20200101", "테스트대표")
    }

    @Test
    fun `검증 결과 digest는 lowercase SHA256만 허용하고 문자열 출력을 가린다`() {
        val digest = BusinessVerificationResultDigest("a".repeat(64))

        assertThat(digest.toString()).isEqualTo("[REDACTED]")
        assertThatThrownBy { BusinessVerificationResultDigest("A".repeat(64)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T09:00:00+09:00")
    }
}
