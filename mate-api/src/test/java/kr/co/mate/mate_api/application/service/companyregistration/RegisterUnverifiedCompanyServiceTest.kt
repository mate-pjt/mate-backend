package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyCommand
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegionLookupPort
import kr.co.mate.mate_api.application.port.out.companyregistration.MissingSignupBusinessStatusWritePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterUnverifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSource
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSourceQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistencePort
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
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.transaction.support.TransactionOperations
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class RegisterUnverifiedCompanyServiceTest {
    private val persistence = mock(UnverifiedCompanyRegistrationPersistencePort::class.java)
    private val regionSourcePort =
        UnverifiedCompanyRegionSourceQueryPort { _, _ ->
            UnverifiedCompanyRegionSource("서울특별시 테스트구 샘플로", PROFILE_OBSERVED_AT)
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
            mock(NtsBusinessVerificationPort::class.java),
            mock(MissingSignupBusinessStatusWritePort::class.java),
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
        const val REGION_ID = 11680L
        val PROFILE_OBSERVED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
