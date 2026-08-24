package kr.co.mate.mate_api.application.service.companypreference

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationContext
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyFullPermissionCompatibilityUseCase
import kr.co.mate.mate_api.application.port.input.companypreference.GetCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.input.companypreference.UpdateCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companypreference.CompanyBidNoticePreferencePersistencePort
import kr.co.mate.mate_api.application.port.out.companypreference.CompanyBidNoticePreferenceReadModel
import kr.co.mate.mate_api.application.port.out.companypreference.UpdateCompanyBidNoticePreferencePersistenceCommand
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.OffsetDateTime

class CompanyBidNoticePreferenceServiceTest {
    @Test
    fun `PATCH company lock 실패는 full-set authorization과 persistence 전에 404다`() {
        val authorization = EnforcingFullPermissionAuthorization(COMPANY_ID)
        val persistence = InMemoryPreferencePort()
        val service = CompanyBidNoticePreferenceService(CompanyMutationLockPort { false }, authorization, persistence, CLOCK)

        val error =
            assertThrows<MateException> {
                service.update(UpdateCompanyBidNoticePreferenceCommand(ACCOUNT_ID, COMPANY_ID, PreferredBidNoticeAmountRange.ANY))
            }

        assertThat(error.errorCode).isEqualTo(CompanyErrorCode.COMPANY_NOT_FOUND)
        assertThat(authorization.calls).isZero()
        assertThat(persistence.calls).isZero()
    }

    @Test
    fun `active ADMIN은 미설정 조회와 같은 값 재요청 및 순차 수정을 할 수 있다`() {
        val persistence = InMemoryPreferencePort()
        val authorization = EnforcingFullPermissionAuthorization(COMPANY_ID)
        val service = CompanyBidNoticePreferenceService(LOCKS, authorization, persistence, CLOCK)

        assertThat(service.get(GetCompanyBidNoticePreferenceCommand(ACCOUNT_ID, COMPANY_ID)).preferredBidNoticeAmountRange)
            .isNull()
        assertThat(
            service
                .update(UpdateCompanyBidNoticePreferenceCommand(ACCOUNT_ID, COMPANY_ID, PreferredBidNoticeAmountRange.ANY))
                .preferredBidNoticeAmountRange,
        ).isEqualTo(PreferredBidNoticeAmountRange.ANY)
        assertThat(
            service
                .update(UpdateCompanyBidNoticePreferenceCommand(ACCOUNT_ID, COMPANY_ID, PreferredBidNoticeAmountRange.ANY))
                .preferredBidNoticeAmountRange,
        ).isEqualTo(PreferredBidNoticeAmountRange.ANY)
        assertThat(
            service
                .update(
                    UpdateCompanyBidNoticePreferenceCommand(
                        ACCOUNT_ID,
                        COMPANY_ID,
                        PreferredBidNoticeAmountRange.AT_LEAST_5_BILLION,
                    ),
                ).preferredBidNoticeAmountRange,
        ).isEqualTo(PreferredBidNoticeAmountRange.AT_LEAST_5_BILLION)
        assertThat(persistence.value).isEqualTo(PreferredBidNoticeAmountRange.AT_LEAST_5_BILLION)
        assertThat(persistence.lastUpdatedAt).isEqualTo(NOW)
        assertThat(authorization.calls).isEqualTo(4)
    }

    @Test
    fun `타회사 ADMIN은 회사 존재 조회 전에 GET과 PATCH가 CM005다`() {
        val persistence = InMemoryPreferencePort()
        val service =
            CompanyBidNoticePreferenceService(
                LOCKS,
                EnforcingFullPermissionAuthorization(COMPANY_ID + 1),
                persistence,
                CLOCK,
            )

        listOf<() -> Unit>(
            { service.get(GetCompanyBidNoticePreferenceCommand(ACCOUNT_ID, COMPANY_ID)) },
            {
                service.update(
                    UpdateCompanyBidNoticePreferenceCommand(ACCOUNT_ID, COMPANY_ID, PreferredBidNoticeAmountRange.ANY),
                )
            },
        ).forEach { action ->
            val error = assertThrows<MateException> { action() }
            assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        }
        assertThat(persistence.calls).isZero()
    }

    @Test
    fun `partial permission과 종료 membership을 나타내는 호환 gate 거부는 GET과 PATCH가 CM005다`() {
        repeat(2) {
            val persistence = InMemoryPreferencePort()
            val service =
                CompanyBidNoticePreferenceService(
                    LOCKS,
                    EnforcingFullPermissionAuthorization(COMPANY_ID, denied = true),
                    persistence,
                    CLOCK,
                )
            val getError =
                assertThrows<MateException> {
                    service.get(GetCompanyBidNoticePreferenceCommand(ACCOUNT_ID, COMPANY_ID))
                }
            val updateError =
                assertThrows<MateException> {
                    service.update(
                        UpdateCompanyBidNoticePreferenceCommand(ACCOUNT_ID, COMPANY_ID, PreferredBidNoticeAmountRange.ANY),
                    )
                }

            assertThat(getError.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
            assertThat(updateError.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
            assertThat(persistence.calls).isZero()
        }
    }

    @Test
    fun `active 회사 없음은 GET 조회와 PATCH lock에서 CO001이다`() {
        val persistence = InMemoryPreferencePort(companyExists = false)
        val service =
            CompanyBidNoticePreferenceService(
                CompanyMutationLockPort { false },
                EnforcingFullPermissionAuthorization(COMPANY_ID),
                persistence,
                CLOCK,
            )

        listOf<() -> Unit>(
            { service.get(GetCompanyBidNoticePreferenceCommand(ACCOUNT_ID, COMPANY_ID)) },
            {
                service.update(
                    UpdateCompanyBidNoticePreferenceCommand(ACCOUNT_ID, COMPANY_ID, PreferredBidNoticeAmountRange.ANY),
                )
            },
        ).forEach { action ->
            val error = assertThrows<MateException> { action() }
            assertThat(error.errorCode).isEqualTo(CompanyErrorCode.COMPANY_NOT_FOUND)
        }
    }

    @Test
    fun `0 이하 회사 ID는 권한과 persistence 확인 전에 INVALID_INPUT이다`() {
        listOf(0L, -1L).forEach { companyId ->
            val authorization = EnforcingFullPermissionAuthorization(COMPANY_ID)
            val persistence = InMemoryPreferencePort()
            val service = CompanyBidNoticePreferenceService(LOCKS, authorization, persistence, CLOCK)

            val getError =
                assertThrows<MateException> {
                    service.get(GetCompanyBidNoticePreferenceCommand(ACCOUNT_ID, companyId))
                }
            val updateError =
                assertThrows<MateException> {
                    service.update(
                        UpdateCompanyBidNoticePreferenceCommand(ACCOUNT_ID, companyId, PreferredBidNoticeAmountRange.ANY),
                    )
                }

            assertThat(getError.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            assertThat(updateError.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            assertThat(authorization.calls).isZero()
            assertThat(persistence.calls).isZero()
        }
    }

    private class EnforcingFullPermissionAuthorization(
        private val authorizedCompanyId: Long,
        private val denied: Boolean = false,
    ) : CompanyFullPermissionCompatibilityUseCase {
        var calls: Int = 0

        override fun requireFullPermissionSet(
            accountId: Long,
            companyId: Long,
        ): CompanyAuthorizationContext {
            calls += 1
            if (denied || companyId != authorizedCompanyId) {
                throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
            }
            return CompanyAuthorizationContext(1L, accountId, companyId)
        }
    }

    private class InMemoryPreferencePort(
        private val companyExists: Boolean = true,
    ) : CompanyBidNoticePreferencePersistencePort {
        var value: PreferredBidNoticeAmountRange? = null
        var calls: Int = 0
        var lastUpdatedAt: OffsetDateTime? = null

        override fun findActive(companyId: Long): CompanyBidNoticePreferenceReadModel? {
            calls += 1
            return if (companyExists) CompanyBidNoticePreferenceReadModel(value) else null
        }

        override fun updateActive(command: UpdateCompanyBidNoticePreferencePersistenceCommand): CompanyBidNoticePreferenceReadModel? {
            calls += 1
            if (!companyExists) return null
            value = command.preferredBidNoticeAmountRange
            lastUpdatedAt = command.updatedAt
            return CompanyBidNoticePreferenceReadModel(value)
        }
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val COMPANY_ID = 77L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-21T12:00:00+09:00")
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), NOW.offset)
        val LOCKS = CompanyMutationLockPort { true }
    }
}
