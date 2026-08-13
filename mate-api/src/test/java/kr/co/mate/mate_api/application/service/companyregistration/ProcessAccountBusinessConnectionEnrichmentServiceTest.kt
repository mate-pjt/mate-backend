package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyInformationPort
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyLookupResult
import kr.co.mate.mate_api.application.port.out.businessverification.NaraRegisteredIndustry
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentClaim
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.ClaimAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CompleteAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.FailAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.FailExhaustedConnectionEnrichmentLeaseCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.ScheduleAccountBusinessConnectionEnrichmentRetryCommand
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentFailureCategory
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.global.config.properties.AccountBusinessConnectionEnrichmentJobProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class ProcessAccountBusinessConnectionEnrichmentServiceTest {
    private lateinit var persistence: AccountBusinessConnectionEnrichmentPersistencePort
    private lateinit var nara: NaraCompanyInformationPort
    private lateinit var service: ProcessAccountBusinessConnectionEnrichmentService

    @BeforeEach
    fun setUp() {
        persistence = mock(AccountBusinessConnectionEnrichmentPersistencePort::class.java)
        nara = mock(NaraCompanyInformationPort::class.java)
        service = ProcessAccountBusinessConnectionEnrichmentService(persistence, nara, AccountBusinessConnectionEnrichmentJobProperties())
        `when`(persistence.failNextExhaustedLease(anyFailExhausted())).thenReturn(false)
    }

    @Test
    fun `나라장터 등록 결과는 회사 인적정보 없이 업종 후보만 completion에 전달한다`() {
        givenClaim(1)
        `when`(nara.findByBusinessNumber(BUSINESS_NUMBER))
            .thenReturn(
                NaraCompanyLookupResult.Registered(
                    NOW,
                    "저장하면 안 되는 회사명",
                    "저장하면 안 되는 대표자",
                    "저장하면 안 되는 주소",
                    null,
                    "저장하면 안 되는 전화번호",
                    listOf(
                        NaraRegisteredIndustry(1, "1440", null, false),
                        NaraRegisteredIndustry(2, "4991", "금속공사업", true),
                    ),
                ),
            )

        assertThat(service.processNext()).isTrue()

        val captor = ArgumentCaptor.forClass(CompleteAccountBusinessConnectionEnrichmentCommand::class.java)
        verify(persistence).complete(captor.capture() ?: completePlaceholder())
        assertThat(captor.value.candidates.map { it.code }).containsExactly("1440", "4991")
        assertThat(
            captor.value.candidates
                .last()
                .representative,
        ).isTrue()
        assertThat(captor.value.toString()).doesNotContain("회사명", "대표자", "주소", "전화번호")
    }

    @Test
    fun `나라장터 미등록은 정상 성공이며 빈 context 후보로 완료한다`() {
        givenClaim(1)
        `when`(nara.findByBusinessNumber(BUSINESS_NUMBER)).thenReturn(NaraCompanyLookupResult.NotRegistered(NOW))

        assertThat(service.processNext()).isTrue()

        val captor = ArgumentCaptor.forClass(CompleteAccountBusinessConnectionEnrichmentCommand::class.java)
        verify(persistence).complete(captor.capture() ?: completePlaceholder())
        assertThat(captor.value.candidates).isEmpty()
    }

    @Test
    fun `세 번째 Nara 실패는 재시도하고 네 번째 실패는 terminal FAILED로 끝낸다`() {
        givenClaim(3)
        `when`(nara.findByBusinessNumber(BUSINESS_NUMBER))
            .thenThrow(OfficialBusinessVerificationException(BusinessVerificationFailureCategory.NARA_RATE_LIMITED))

        assertThat(service.processNext()).isTrue()
        val retry = ArgumentCaptor.forClass(ScheduleAccountBusinessConnectionEnrichmentRetryCommand::class.java)
        verify(persistence).scheduleRetry(retry.capture() ?: retryPlaceholder())
        assertThat(retry.value.attemptCount).isEqualTo(3)
        assertThat(retry.value.failureCategory).isEqualTo(AccountBusinessConnectionEnrichmentFailureCategory.NARA_RATE_LIMITED)

        org.mockito.Mockito.reset(persistence, nara)
        `when`(persistence.failNextExhaustedLease(anyFailExhausted())).thenReturn(false)
        givenClaim(4)
        `when`(nara.findByBusinessNumber(BUSINESS_NUMBER))
            .thenThrow(OfficialBusinessVerificationException(BusinessVerificationFailureCategory.NARA_UNAVAILABLE))

        assertThat(service.processNext()).isTrue()
        val failure = ArgumentCaptor.forClass(FailAccountBusinessConnectionEnrichmentCommand::class.java)
        verify(persistence).markFailed(failure.capture() ?: failPlaceholder())
        assertThat(failure.value.attemptCount).isEqualTo(4)
        verify(persistence, never()).scheduleRetry(anyRetry())
    }

    @Test
    fun `네 번째 만료 lease를 회수한 tick은 Nara를 호출하지 않는다`() {
        `when`(persistence.failNextExhaustedLease(anyFailExhausted())).thenReturn(true)

        assertThat(service.processNext()).isTrue()

        verify(persistence, never()).claimNext(anyClaim())
        verifyNoInteractions(nara)
    }

    private fun givenClaim(attemptCount: Int) {
        `when`(persistence.claimNext(anyClaim()))
            .thenReturn(
                AccountBusinessConnectionEnrichmentClaim(
                    JOB_ID,
                    CONNECTION_ID,
                    LEASE_OWNER,
                    attemptCount,
                    NOW.plusMinutes(5),
                    BUSINESS_NUMBER,
                ),
            )
    }

    private fun anyClaim(): ClaimAccountBusinessConnectionEnrichmentCommand =
        any(ClaimAccountBusinessConnectionEnrichmentCommand::class.java)
            ?: ClaimAccountBusinessConnectionEnrichmentCommand(UUID.randomUUID(), java.time.Duration.ofMinutes(1))

    private fun anyFailExhausted(): FailExhaustedConnectionEnrichmentLeaseCommand =
        any(FailExhaustedConnectionEnrichmentLeaseCommand::class.java) ?: FailExhaustedConnectionEnrichmentLeaseCommand()

    private fun anyRetry(): ScheduleAccountBusinessConnectionEnrichmentRetryCommand =
        any(ScheduleAccountBusinessConnectionEnrichmentRetryCommand::class.java) ?: retryPlaceholder()

    private fun retryPlaceholder() =
        ScheduleAccountBusinessConnectionEnrichmentRetryCommand(
            JOB_ID,
            CONNECTION_ID,
            LEASE_OWNER,
            1,
            AccountBusinessConnectionEnrichmentFailureCategory.NARA_UNAVAILABLE,
        )

    private fun completePlaceholder() =
        CompleteAccountBusinessConnectionEnrichmentCommand(JOB_ID, CONNECTION_ID, LEASE_OWNER, 1, emptyList())

    private fun failPlaceholder() =
        FailAccountBusinessConnectionEnrichmentCommand(
            JOB_ID,
            CONNECTION_ID,
            LEASE_OWNER,
            4,
            AccountBusinessConnectionEnrichmentFailureCategory.NARA_UNAVAILABLE,
        )

    private companion object {
        val JOB_ID: UUID = UUID.randomUUID()
        val CONNECTION_ID: UUID = UUID.randomUUID()
        val LEASE_OWNER: UUID = UUID.randomUUID()
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T01:00:00Z")
        const val BUSINESS_NUMBER = "1234567891"
    }
}
