package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.out.businessverification.BusinessRegistrationVerificationPersistencePort
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationEnqueueOutcome
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationJobClaim
import kr.co.mate.mate_api.application.port.out.businessverification.ClaimBusinessVerificationJobCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteAcceptedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteRejectedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.FailBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.FailExhaustedBusinessVerificationLeaseCommand
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyInformationPort
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyLookupResult
import kr.co.mate.mate_api.application.port.out.businessverification.NaraRegisteredIndustry
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessStatusResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.application.port.out.businessverification.RecoverOrphanedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.ScheduleBusinessVerificationRetryCommand
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobIdentity
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationRejectionReason
import kr.co.mate.mate_api.domain.businessverification.NaraCompanyLookupStatus
import kr.co.mate.mate_api.global.config.properties.BusinessVerificationJobProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.any
import org.mockito.Mockito.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class ProcessBusinessRegistrationVerificationServiceTest {
    private lateinit var persistence: BusinessRegistrationVerificationPersistencePort
    private lateinit var nts: NtsBusinessVerificationPort
    private lateinit var nara: NaraCompanyInformationPort
    private lateinit var service: ProcessBusinessRegistrationVerificationService

    @BeforeEach
    fun setUp() {
        persistence = mock(BusinessRegistrationVerificationPersistencePort::class.java)
        nts = mock(NtsBusinessVerificationPort::class.java)
        nara = mock(NaraCompanyInformationPort::class.java)
        service =
            ProcessBusinessRegistrationVerificationService(
                persistence,
                nts,
                nara,
                BusinessVerificationJobProperties(),
                JsonMapper.builder().build(),
                Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
            )
        `when`(persistence.recoverNextOrphanedOcrSuccess(anyRecoverCommand()))
            .thenReturn(BusinessVerificationEnqueueOutcome.REJECTED)
        `when`(persistence.failNextExhaustedLease(anyFailExhaustedLeaseCommand()))
            .thenReturn(false)
    }

    @Test
    fun `진위 일치와 계속사업자는 나라장터 조회 뒤 회사 확인 제안으로 완료한다`() {
        givenClaim(attemptCount = 1)
        `when`(nts.validate(anyValidationCommand()))
            .thenReturn(NtsBusinessValidationResult("01", CHECKED_AT))
        `when`(nts.findStatus(BUSINESS_NUMBER)).thenReturn(NtsBusinessStatusResult("01", CHECKED_AT))
        `when`(nara.findByBusinessNumber(BUSINESS_NUMBER))
            .thenReturn(
                NaraCompanyLookupResult.Registered(
                    checkedAt = CHECKED_AT,
                    companyName = "제안 회사",
                    representativeName = REPRESENTATIVE_NAME,
                    baseAddress = "제안 주소",
                    detailAddress = null,
                    telephoneNumber = "042-000-0000",
                    industries = listOf(NaraRegisteredIndustry(1, "1440", null, true)),
                ),
            )

        assertThat(service.processNext()).isTrue()

        val validation = ArgumentCaptor.forClass(NtsBusinessValidationCommand::class.java)
        verify(nts).validate(validation.capture() ?: validationCommandPlaceholder())
        assertThat(validation.value.businessNumber).isEqualTo(BUSINESS_NUMBER)
        assertThat(validation.value.openingDate).isEqualTo(OPENING_DATE)
        assertThat(validation.value.representativeName).isEqualTo(REPRESENTATIVE_NAME)
        val completion = ArgumentCaptor.forClass(CompleteAcceptedBusinessVerificationCommand::class.java)
        val completionPlaceholder = mock(CompleteAcceptedBusinessVerificationCommand::class.java)
        verify(persistence).completeAccepted(completion.capture() ?: completionPlaceholder)
        assertThat(completion.value.naraProposal.lookupStatus).isEqualTo(NaraCompanyLookupStatus.REGISTERED)
        assertThat(
            completion.value.naraProposal.industries
                .single()
                .industryName,
        ).isNull()
        assertThat(completion.value.resultDigest.value).matches("^[0-9a-f]{64}$")
        assertThat(completion.value.completedAt).isEqualTo(NOW)
        assertThat(completion.value.toString()).doesNotContain(BUSINESS_NUMBER, REPRESENTATIVE_NAME, OPENING_DATE)
    }

    @Test
    fun `진위 불일치는 상태와 나라장터를 조회하지 않고 즉시 거절한다`() {
        givenClaim(attemptCount = 1)
        `when`(nts.validate(anyValidationCommand()))
            .thenReturn(NtsBusinessValidationResult("02", CHECKED_AT))

        assertThat(service.processNext()).isTrue()

        verify(nts, never()).findStatus(anyString())
        verifyNoInteractions(nara)
        val rejection = ArgumentCaptor.forClass(CompleteRejectedBusinessVerificationCommand::class.java)
        val rejectionPlaceholder = mock(CompleteRejectedBusinessVerificationCommand::class.java)
        verify(persistence).completeRejected(rejection.capture() ?: rejectionPlaceholder)
        assertThat(rejection.value.rejectionReason)
            .isEqualTo(BusinessVerificationRejectionReason.NTS_AUTHENTICITY_MISMATCH)
        assertThat(rejection.value.ntsBusinessStatus).isNull()
        assertThat(rejection.value.completedAt).isEqualTo(NOW)
        assertThat(rejection.value.toString()).doesNotContain(BUSINESS_NUMBER, REPRESENTATIVE_NAME, OPENING_DATE)
    }

    @Test
    fun `휴업 사업자는 나라장터를 조회하지 않고 거절한다`() {
        givenClaim(attemptCount = 2)
        `when`(nts.validate(anyValidationCommand()))
            .thenReturn(NtsBusinessValidationResult("01", CHECKED_AT))
        `when`(nts.findStatus(BUSINESS_NUMBER)).thenReturn(NtsBusinessStatusResult("02", CHECKED_AT))

        assertThat(service.processNext()).isTrue()

        verifyNoInteractions(nara)
        val rejection = ArgumentCaptor.forClass(CompleteRejectedBusinessVerificationCommand::class.java)
        val rejectionPlaceholder = mock(CompleteRejectedBusinessVerificationCommand::class.java)
        verify(persistence).completeRejected(rejection.capture() ?: rejectionPlaceholder)
        assertThat(rejection.value.rejectionReason).isEqualTo(BusinessVerificationRejectionReason.BUSINESS_NOT_ACTIVE)
        assertThat(rejection.value.ntsBusinessStatus?.statusCode).isEqualTo("02")
    }

    @Test
    fun `외부 API 일시 실패는 네 번째 전까지 같은 job을 재예약한다`() {
        givenClaim(attemptCount = 3)
        `when`(nts.validate(anyValidationCommand()))
            .thenThrow(OfficialBusinessVerificationException(BusinessVerificationFailureCategory.NTS_RATE_LIMITED))

        assertThat(service.processNext()).isTrue()

        val retry = ArgumentCaptor.forClass(ScheduleBusinessVerificationRetryCommand::class.java)
        verify(persistence).scheduleRetry(retry.capture() ?: scheduleRetryCommandPlaceholder())
        assertThat(retry.value.attemptCount).isEqualTo(3)
        assertThat(retry.value.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NTS_RATE_LIMITED)
        verify(persistence, never()).markFailed(anyFailCommand())
        verifyNoInteractions(nara)
    }

    @Test
    fun `나라장터 일시 실패는 증명서 OCR을 다시 만들지 않고 같은 검증 job을 재예약한다`() {
        givenClaim(attemptCount = 2)
        `when`(nts.validate(anyValidationCommand()))
            .thenReturn(NtsBusinessValidationResult("01", CHECKED_AT))
        `when`(nts.findStatus(BUSINESS_NUMBER)).thenReturn(NtsBusinessStatusResult("01", CHECKED_AT))
        `when`(nara.findByBusinessNumber(BUSINESS_NUMBER))
            .thenThrow(OfficialBusinessVerificationException(BusinessVerificationFailureCategory.NARA_UNAVAILABLE))

        assertThat(service.processNext()).isTrue()

        val retry = ArgumentCaptor.forClass(ScheduleBusinessVerificationRetryCommand::class.java)
        verify(persistence).scheduleRetry(retry.capture() ?: scheduleRetryCommandPlaceholder())
        assertThat(retry.value.identity).isEqualTo(IDENTITY)
        assertThat(retry.value.attemptCount).isEqualTo(2)
        assertThat(retry.value.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NARA_UNAVAILABLE)
        verify(persistence, never()).markFailed(anyFailCommand())
    }

    @Test
    fun `네 번째 일시 실패는 OCR을 재실행하지 않고 검증 수동 재시도 상태로 종료한다`() {
        givenClaim(attemptCount = 4)
        `when`(nts.validate(anyValidationCommand()))
            .thenThrow(OfficialBusinessVerificationException(BusinessVerificationFailureCategory.NTS_UNAVAILABLE))

        assertThat(service.processNext()).isTrue()

        val failure = ArgumentCaptor.forClass(FailBusinessVerificationCommand::class.java)
        verify(persistence).markFailed(failure.capture() ?: failCommandPlaceholder())
        assertThat(failure.value.attemptCount).isEqualTo(4)
        assertThat(failure.value.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NTS_UNAVAILABLE)
        verify(persistence, never()).scheduleRetry(anyScheduleRetryCommand())
        verifyNoInteractions(nara)
    }

    @Test
    fun `고아 OCR 성공을 복구한 scheduler tick은 외부 API를 호출하지 않는다`() {
        `when`(persistence.recoverNextOrphanedOcrSuccess(anyRecoverCommand()))
            .thenReturn(BusinessVerificationEnqueueOutcome.APPLIED)

        assertThat(service.processNext()).isTrue()

        verify(persistence, never()).claimNext(anyClaimCommand())
        verifyNoInteractions(nts, nara)
    }

    private fun givenClaim(attemptCount: Int) {
        `when`(persistence.claimNext(anyClaimCommand()))
            .thenReturn(
                BusinessVerificationJobClaim(
                    identity = IDENTITY,
                    verificationGeneration = 1,
                    attemptCount = attemptCount,
                    leaseOwner = LEASE_OWNER,
                    leaseUntil = NOW.plusMinutes(5),
                    businessNumber = BUSINESS_NUMBER,
                    representativeName = REPRESENTATIVE_NAME,
                    openingDate = OPENING_DATE,
                ),
            )
    }

    private fun anyRecoverCommand(): RecoverOrphanedBusinessVerificationCommand =
        any(RecoverOrphanedBusinessVerificationCommand::class.java)
            ?: RecoverOrphanedBusinessVerificationCommand(UUID.randomUUID())

    private fun anyFailExhaustedLeaseCommand(): FailExhaustedBusinessVerificationLeaseCommand =
        any(FailExhaustedBusinessVerificationLeaseCommand::class.java)
            ?: FailExhaustedBusinessVerificationLeaseCommand()

    private fun anyValidationCommand(): NtsBusinessValidationCommand =
        any(NtsBusinessValidationCommand::class.java) ?: validationCommandPlaceholder()

    private fun validationCommandPlaceholder(): NtsBusinessValidationCommand =
        NtsBusinessValidationCommand(BUSINESS_NUMBER, OPENING_DATE, REPRESENTATIVE_NAME)

    private fun anyClaimCommand(): ClaimBusinessVerificationJobCommand =
        any(ClaimBusinessVerificationJobCommand::class.java)
            ?: ClaimBusinessVerificationJobCommand(UUID.randomUUID(), java.time.Duration.ofMinutes(1))

    private fun anyScheduleRetryCommand(): ScheduleBusinessVerificationRetryCommand =
        any(ScheduleBusinessVerificationRetryCommand::class.java) ?: scheduleRetryCommandPlaceholder()

    private fun scheduleRetryCommandPlaceholder(): ScheduleBusinessVerificationRetryCommand =
        ScheduleBusinessVerificationRetryCommand(
            IDENTITY,
            LEASE_OWNER,
            1,
            BusinessVerificationFailureCategory.NTS_UNAVAILABLE,
        )

    private fun anyFailCommand(): FailBusinessVerificationCommand =
        any(FailBusinessVerificationCommand::class.java) ?: failCommandPlaceholder()

    private fun failCommandPlaceholder(): FailBusinessVerificationCommand =
        FailBusinessVerificationCommand(
            IDENTITY,
            LEASE_OWNER,
            4,
            BusinessVerificationFailureCategory.NTS_UNAVAILABLE,
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.ofInstant(Instant.parse("2026-08-13T01:00:00Z"), ZoneOffset.UTC)
        val CHECKED_AT: OffsetDateTime = NOW.minusSeconds(1)
        val IDENTITY = BusinessVerificationJobIdentity(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
        val LEASE_OWNER: UUID = UUID.randomUUID()
        const val BUSINESS_NUMBER = "1234567891"
        const val REPRESENTATIVE_NAME = "대표자"
        const val OPENING_DATE = "20200101"
    }
}
