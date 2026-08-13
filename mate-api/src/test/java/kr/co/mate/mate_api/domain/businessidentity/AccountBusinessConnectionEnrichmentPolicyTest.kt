package kr.co.mate.mate_api.domain.businessidentity

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class AccountBusinessConnectionEnrichmentPolicyTest {
    @Test
    fun `총 4회 정책은 첫 세 실패 뒤 5초 10초 15초에 재시도하고 네 번째에는 종료한다`() {
        assertThat(AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS).isEqualTo(4)
        assertThat(AccountBusinessConnectionEnrichmentPolicy.nextAttemptAt(1, NOW)).isEqualTo(NOW.plusSeconds(5))
        assertThat(AccountBusinessConnectionEnrichmentPolicy.nextAttemptAt(2, NOW)).isEqualTo(NOW.plusSeconds(10))
        assertThat(AccountBusinessConnectionEnrichmentPolicy.nextAttemptAt(3, NOW)).isEqualTo(NOW.plusSeconds(15))
        assertThat(AccountBusinessConnectionEnrichmentPolicy.nextAttemptAt(4, NOW)).isNull()
        assertThat(AccountBusinessConnectionEnrichmentFailureCategory.entries)
            .contains(AccountBusinessConnectionEnrichmentFailureCategory.PROCESSING_TIMEOUT)
        assertThatThrownBy { AccountBusinessConnectionEnrichmentPolicy.nextAttemptAt(0, NOW) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T01:00:00Z")
    }
}
