package kr.co.mate.mate_api.domain.companydocument

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class CompanyDocumentOcrJobTest {
    @Test
    fun `최초 실행 뒤 5초 10초 15초만 재시도하고 네 번째 시도에서 종료한다`() {
        assertThat(CompanyDocumentOcrRetryPolicy.MAX_ATTEMPTS).isEqualTo(4)
        assertThat(CompanyDocumentOcrRetryPolicy.nextAttemptAt(1, FAILED_AT)).isEqualTo(FAILED_AT.plusSeconds(5))
        assertThat(CompanyDocumentOcrRetryPolicy.nextAttemptAt(2, FAILED_AT)).isEqualTo(FAILED_AT.plusSeconds(10))
        assertThat(CompanyDocumentOcrRetryPolicy.nextAttemptAt(3, FAILED_AT)).isEqualTo(FAILED_AT.plusSeconds(15))
        assertThat(CompanyDocumentOcrRetryPolicy.nextAttemptAt(4, FAILED_AT)).isNull()
    }

    @Test
    fun `다섯 번째 시도 번호는 정책 입력으로 허용하지 않는다`() {
        assertThatThrownBy { CompanyDocumentOcrRetryPolicy.nextAttemptAt(5, FAILED_AT) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `일시 시스템 오류만 재시도 가능하다`() {
        assertThat(
            CompanyDocumentOcrFailureCategory.entries.filter { it.retryable },
        ).containsExactly(
            CompanyDocumentOcrFailureCategory.PROCESSING_TIMEOUT,
            CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE,
            CompanyDocumentOcrFailureCategory.INTERNAL_ERROR,
            CompanyDocumentOcrFailureCategory.UPSTREAM_UNAVAILABLE,
        )
    }

    @Test
    fun `job identity 문자열은 checksum을 노출하지 않는다`() {
        val identity = CompanyDocumentOcrJobIdentity(UUID.randomUUID(), UUID.randomUUID(), SHA256)

        assertThat(identity.toString()).doesNotContain(SHA256)
    }

    private companion object {
        val FAILED_AT: OffsetDateTime = OffsetDateTime.of(2026, 8, 13, 10, 0, 0, 0, ZoneOffset.UTC)
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
