package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyCommand
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessStatusResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegionLookupPort
import kr.co.mate.mate_api.application.port.out.companyregistration.MissingSignupBusinessStatusWritePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterUnverifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupBusinessStatusCheck
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSource
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSourceQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistencePort
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.company.CompanyAddressRegionCandidate
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.companyregistration.CompanyOnboardingRequestDigest
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.exception.CompanyRegistrationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.transaction.support.TransactionOperations
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class RegisterUnverifiedCompanyServiceTest {
    private val persistence = mock(UnverifiedCompanyRegistrationPersistencePort::class.java)
    private val nts = mock(NtsBusinessVerificationPort::class.java)
    private val statusWriter = mock(MissingSignupBusinessStatusWritePort::class.java)
    private val request = command()
    private val target = SignupBusinessStatusCheck(request.accountId, request.connectionId, UUID.randomUUID(), "1234567890")
    private val unchecked = UnverifiedCompanyRegionSource(ADDRESS, PROFILE_OBSERVED_AT, statusCheck = target)
    private val regionSourcePort =
        mock(UnverifiedCompanyRegionSourceQueryPort::class.java).apply {
            `when`(find(request.accountId, request.connectionId))
                .thenReturn(UnverifiedCompanyRegionSource(ADDRESS, PROFILE_OBSERVED_AT))
        }
    private val regionResolver =
        CompanyAddressRegionResolver(
            CompanyRegionLookupPort { _, _ ->
                listOf(CompanyAddressRegionCandidate(REGION_ID, 2, "서울특별시 테스트구"))
            },
            Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC),
        )
    private val service =
        RegisterUnverifiedCompanyService(
            persistence,
            CompanyOnboardingRequestDigester(),
            regionSourcePort,
            regionResolver,
            mock(CompanyRegistrationManualProfileWriter::class.java),
            nts,
            statusWriter,
            TransactionOperations.withoutTransaction(),
        )

    @Test
    fun `공개 회사값 없이 대표자 선택과 선호만 정규화해 ADMIN 결과를 반환한다`() {
        `when`(persistence.register(anyCommand()))
            .thenReturn(UnverifiedCompanyRegistrationPersistenceOutcome.Registered(1L, 2L, 3L, "대표자", true, false))

        val result = service.register(command())

        val captor = ArgumentCaptor.forClass(RegisterUnverifiedCompanyPersistenceCommand::class.java)
        verify(persistence).register(captor.capture() ?: placeholderCommand())
        assertThat(captor.value.positionSelection.representative).isTrue()
        assertThat(captor.value.preferredBidNoticeAmountRange).isEqualTo(PreferredBidNoticeAmountRange.ANY)
        assertThat(captor.value.expectedProfileObservedAt).isEqualTo(PROFILE_OBSERVED_AT)
        assertThat(captor.value.regionId).isEqualTo(REGION_ID)
        assertThat(result.role).isEqualTo(CompanyRole.ADMIN)
        assertThat(result.verificationStatus).isEqualTo(CompanyVerificationStatus.UNVERIFIED)
    }

    @Test
    fun `비대표자는 회사 직급을 정규화하고 digest에서 선택 변경을 구분한다`() {
        `when`(persistence.register(anyCommand()))
            .thenReturn(UnverifiedCompanyRegistrationPersistenceOutcome.Registered(1L, 2L, 4L, "팀장", false, false))
        service.register(command(representative = false, positionName = "  팀장 "))

        val captor = ArgumentCaptor.forClass(RegisterUnverifiedCompanyPersistenceCommand::class.java)
        verify(persistence).register(captor.capture() ?: placeholderCommand())
        assertThat(captor.value.positionSelection.positionName.value).isEqualTo("팀장")
        assertThat(captor.value.requestDigest.value).hasSize(64)
    }

    @Test
    fun `대표자 직급 모순과 비대표자 직급 누락은 입력 오류다`() {
        listOf(command(positionName = "사원"), command(representative = false, positionName = null)).forEach { invalid ->
            assertThatThrownBy { service.register(invalid) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
    }

    @Test
    fun `회사 존재와 수집 미완료를 구분해 공개 오류로 변환한다`() {
        `when`(persistence.register(anyCommand()))
            .thenReturn(UnverifiedCompanyRegistrationPersistenceOutcome.CompanyAlreadyExists)
            .thenReturn(UnverifiedCompanyRegistrationPersistenceOutcome.SignupProfileNotReady)

        assertThatThrownBy { service.register(command()) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyRegistrationErrorCode.COMPANY_ALREADY_EXISTS)
            }
        assertThatThrownBy { service.register(command()) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyRegistrationErrorCode.SIGNUP_PROFILE_NOT_READY)
            }
    }

    @ParameterizedTest
    @CsvSource("01, ACTIVE", "02, SUSPENDED")
    @DisplayName("등록 직전 국세청에서 계속 또는 휴업을 확인하면 해당 상태를 저장한 뒤 회사를 등록한다")
    fun register_missingStatus_savesStatusBeforeRegistration(
        code: String,
        status: NtsBusinessStatus,
    ) {
        `when`(regionSourcePort.find(request.accountId, request.connectionId)).thenReturn(unchecked)
        `when`(nts.findStatus(target.businessNumber)).thenReturn(NtsBusinessStatusResult(code, PROFILE_OBSERVED_AT))
        `when`(statusWriter.saveIfCurrent(target, status)).thenReturn(true)
        `when`(persistence.register(anyCommand()))
            .thenReturn(UnverifiedCompanyRegistrationPersistenceOutcome.Registered(1L, 2L, 3L, "대표자", true, false))

        val result = service.register(request)

        val order = inOrder(statusWriter, persistence)
        order.verify(statusWriter).saveIfCurrent(target, status)
        order.verify(persistence).register(anyCommand())
        assertThat(result.companyId).isEqualTo(1L)
    }

    @Test
    @DisplayName("다른 요청이 먼저 상태를 확인했다면 뒤늦은 폐업 응답 대신 최신 기본정보로 등록한다")
    fun register_statusAlreadyConfirmed_registersWithLatestProfile() {
        val latestTime = PROFILE_OBSERVED_AT.plusMinutes(1)
        givenConcurrentUpdate("03", NtsBusinessStatus.CLOSED, UnverifiedCompanyRegionSource(ADDRESS, latestTime))
        `when`(persistence.register(anyCommand()))
            .thenReturn(UnverifiedCompanyRegistrationPersistenceOutcome.Registered(1L, 2L, 3L, "대표자", true, false))

        val result = service.register(request)

        verify(statusWriter).saveIfCurrent(target, NtsBusinessStatus.CLOSED)
        val captor = ArgumentCaptor.forClass(RegisterUnverifiedCompanyPersistenceCommand::class.java)
        verify(persistence).register(captor.capture() ?: placeholderCommand())
        assertThat(captor.value.expectedProfileObservedAt).isEqualTo(latestTime)
        assertThat(result.companyId).isEqualTo(1L)
    }

    @Test
    @DisplayName("같은 요청으로 등록이 먼저 끝나면 기존 등록 결과를 반환한다")
    fun register_concurrentlyClaimed_returnsExistingRegistration() {
        givenConcurrentUpdate("01", NtsBusinessStatus.ACTIVE, UnverifiedCompanyRegionSource(ADDRESS, PROFILE_OBSERVED_AT))
        val existing = UnverifiedCompanyRegistrationPersistenceOutcome.Registered(41L, 52L, 63L, "대표자", true, replayed = true)
        `when`(persistence.register(anyCommand())).thenReturn(existing)

        val result = service.register(request)

        verify(statusWriter).saveIfCurrent(target, NtsBusinessStatus.ACTIVE)
        verify(regionSourcePort, times(2)).find(request.accountId, request.connectionId)
        val captor = ArgumentCaptor.forClass(RegisterUnverifiedCompanyPersistenceCommand::class.java)
        verify(persistence).register(captor.capture() ?: placeholderCommand())
        assertThat(captor.value.idempotencyKey).isEqualTo(request.idempotencyKey)
        assertThat(result.companyId).isEqualTo(existing.companyId)
        assertThat(result.membershipId).isEqualTo(existing.membershipId)
    }

    @Test
    @DisplayName("다른 요청이 먼저 폐업을 저장하면 뒤늦은 계속 응답으로 등록하지 않는다")
    fun register_concurrentlyClosed_rejectsRegistration() {
        val closed = UnverifiedCompanyRegionSource(null, null, businessClosed = true)
        assertConcurrentRejection(closed, CompanyRegistrationErrorCode.BUSINESS_CLOSED)
    }

    @Test
    @DisplayName("보완 조회 중 연결이 해제되면 회사를 등록하지 않는다")
    fun register_connectionReleased_rejectsRegistration() {
        assertConcurrentRejection(null, CompanyRegistrationErrorCode.SIGNUP_PROFILE_NOT_READY)
    }

    @Test
    @DisplayName("보완 결과를 저장하지 못하고 재조회해도 여전히 미확인이면 회사를 등록하지 않는다")
    fun register_statusStillMissing_rejectsRegistration() {
        assertConcurrentRejection(unchecked, CompanyRegistrationErrorCode.SIGNUP_PROFILE_NOT_READY)
    }

    private fun assertConcurrentRejection(
        latest: UnverifiedCompanyRegionSource?,
        expected: CompanyRegistrationErrorCode,
    ) {
        givenConcurrentUpdate("01", NtsBusinessStatus.ACTIVE, latest)

        assertThatThrownBy { service.register(request) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(expected)
            }
        verify(statusWriter).saveIfCurrent(target, NtsBusinessStatus.ACTIVE)
        verify(regionSourcePort, times(2)).find(request.accountId, request.connectionId)
        verifyNoInteractions(persistence)
    }

    private fun givenConcurrentUpdate(
        code: String,
        status: NtsBusinessStatus,
        latest: UnverifiedCompanyRegionSource?,
    ) {
        `when`(regionSourcePort.find(request.accountId, request.connectionId)).thenReturn(unchecked).thenReturn(latest)
        `when`(nts.findStatus(target.businessNumber)).thenReturn(NtsBusinessStatusResult(code, PROFILE_OBSERVED_AT))
        `when`(statusWriter.saveIfCurrent(target, status)).thenReturn(false)
    }

    private fun command(
        representative: Boolean = true,
        positionName: String? = null,
    ) = RegisterUnverifiedCompanyCommand(
        accountId = 42L,
        idempotencyKey = UUID.fromString("00000000-0000-0000-0000-000000000147"),
        connectionId = UUID.fromString("10000000-0000-0000-0000-000000000147"),
        preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.ANY,
        representative = representative,
        positionName = positionName,
    )

    private fun anyCommand(): RegisterUnverifiedCompanyPersistenceCommand =
        org.mockito.ArgumentMatchers.any(RegisterUnverifiedCompanyPersistenceCommand::class.java)
            ?: placeholderCommand()

    private fun placeholderCommand() =
        RegisterUnverifiedCompanyPersistenceCommand(
            accountId = 1L,
            idempotencyKey = UUID.randomUUID(),
            requestDigest = CompanyOnboardingRequestDigest("a".repeat(64)),
            connectionId = UUID.randomUUID(),
            expectedProfileObservedAt = PROFILE_OBSERVED_AT,
            regionId = REGION_ID,
            preferredBidNoticeAmountRange = null,
            positionSelection = CompanyRegistrationPositionSelection(true, CompanyPositionName.representative()),
        )

    private companion object {
        const val ADDRESS = "서울특별시 테스트구 샘플로"
        const val REGION_ID = 11680L
        val PROFILE_OBSERVED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
