package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnection
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentFailureCategory
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionSource
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

class AccountBusinessConnectionEnrichmentPersistenceContractTest {
    @Test
    fun `lease는 양수이면서 최대 5분이어야 한다`() {
        assertThatThrownBy { ClaimAccountBusinessConnectionEnrichmentCommand(UUID.randomUUID(), Duration.ZERO) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            ClaimAccountBusinessConnectionEnrichmentCommand(UUID.randomUUID(), Duration.ofMinutes(5).plusMillis(1))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `claim은 1부터 4까지의 attempt와 정규화된 10자리 번호만 허용한다`() {
        assertThatThrownBy {
            AccountBusinessConnectionEnrichmentClaim(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                0,
                NOW,
                "1234567891",
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            AccountBusinessConnectionEnrichmentClaim(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                NOW,
                "123-45-67891",
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `완료 후보는 등록순과 업종 code가 각각 유일해야 한다`() {
        val common = listOf(candidate(1, "1440"), candidate(1, "4991"))
        assertThatThrownBy { complete(common) }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy { complete(listOf(candidate(1, "1440"), candidate(2, "1440"))) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `재시도와 terminal 실패는 네 번째 경계를 침범할 수 없다`() {
        assertThatThrownBy {
            ScheduleAccountBusinessConnectionEnrichmentRetryCommand(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                4,
                AccountBusinessConnectionEnrichmentFailureCategory.NARA_UNAVAILABLE,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            FailAccountBusinessConnectionEnrichmentCommand(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                3,
                AccountBusinessConnectionEnrichmentFailureCategory.NARA_UNAVAILABLE,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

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

    private fun complete(candidates: List<AccountBusinessConnectionIndustryCandidate>) =
        CompleteAccountBusinessConnectionEnrichmentCommand(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            1,
            candidates,
        )

    private fun candidate(
        order: Int,
        code: String,
    ) = AccountBusinessConnectionIndustryCandidate(order, code, null, false)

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
