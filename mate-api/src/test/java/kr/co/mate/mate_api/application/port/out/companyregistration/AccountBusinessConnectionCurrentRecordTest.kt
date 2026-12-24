package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnection
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionSource
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import java.time.OffsetDateTime
import java.util.UUID

class AccountBusinessConnectionCurrentRecordTest {
    @Test
    fun `현재 record는 active number-only unverified 조합만 허용한다`() {
        val connection = activeConnection()
        assertThatThrownBy {
            AccountBusinessConnectionCurrentRecord(
                connection,
                BusinessIdentityStatus.VERIFIED,
                AccountBusinessConnectionEnrichmentStatus.PENDING,
                null,
                null,
                null,
                mock(CompanyProfileEnrichmentRunResult::class.java),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            AccountBusinessConnectionPrimaryIndustryRecord(0, "1440", "업종", NOW)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun activeConnection() =
        AccountBusinessConnection(
            UUID.randomUUID(),
            1,
            BusinessNumber("1234567891"),
            AccountBusinessConnectionStatus.ACTIVE,
            AccountBusinessConnectionSource.NUMBER_ONLY,
            NOW,
            null,
            null,
            null,
            NOW,
            NOW,
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T01:00:00Z")
    }
}
