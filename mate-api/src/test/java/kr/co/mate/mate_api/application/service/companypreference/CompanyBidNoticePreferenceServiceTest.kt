package kr.co.mate.mate_api.application.service.companypreference

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companypreference.GetCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.input.companypreference.UpdateCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.out.companypreference.CompanyBidNoticePreferencePersistencePort
import kr.co.mate.mate_api.application.port.out.companypreference.CompanyBidNoticePreferenceReadModel
import kr.co.mate.mate_api.application.port.out.companypreference.UpdateCompanyBidNoticePreferencePersistenceCommand
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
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
    fun `active ADMIN은 미설정 조회와 같은 값 재요청 및 순차 수정을 할 수 있다`() {
        val persistence = InMemoryPreferencePort()
        val service = CompanyBidNoticePreferenceService(EnforcingMembershipQuery(membership()), persistence, CLOCK)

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
    }

    @Test
    fun `타회사 ADMIN은 회사 존재 조회 전에 GET과 PATCH가 CM005다`() {
        val persistence = InMemoryPreferencePort()
        val service = CompanyBidNoticePreferenceService(EnforcingMembershipQuery(membership(COMPANY_ID + 1)), persistence, CLOCK)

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
    fun `AGENT VIEWER와 종료 membership은 GET과 PATCH가 CM005다`() {
        val deniedMemberships =
            listOf(
                membership(role = CompanyRole.AGENT),
                membership(role = CompanyRole.VIEWER),
                membership(status = CompanyMembershipStatus.LEFT),
                membership(status = CompanyMembershipStatus.REMOVED),
            )

        deniedMemberships.forEach { denied ->
            val persistence = InMemoryPreferencePort()
            val service = CompanyBidNoticePreferenceService(EnforcingMembershipQuery(denied), persistence, CLOCK)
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
    fun `권한 확인 뒤 active 회사가 없으면 GET과 PATCH가 CO001이다`() {
        val persistence = InMemoryPreferencePort(companyExists = false)
        val service = CompanyBidNoticePreferenceService(EnforcingMembershipQuery(membership()), persistence, CLOCK)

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
            val membershipQuery = EnforcingMembershipQuery(membership())
            val persistence = InMemoryPreferencePort()
            val service = CompanyBidNoticePreferenceService(membershipQuery, persistence, CLOCK)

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
            assertThat(membershipQuery.calls).isZero()
            assertThat(persistence.calls).isZero()
        }
    }

    private class EnforcingMembershipQuery(
        private val result: CompanyMembershipResult,
    ) : CompanyMembershipQueryUseCase {
        var calls: Int = 0

        override fun findActive(accountId: Long): CompanyMembershipResult? = result.takeIf { it.status == CompanyMembershipStatus.ACTIVE }

        override fun requireRole(
            accountId: Long,
            requiredRole: CompanyRole,
        ): CompanyMembershipResult {
            calls += 1
            if (result.status != CompanyMembershipStatus.ACTIVE || !result.role.includes(requiredRole)) {
                throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
            }
            return result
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

    private fun membership(
        companyId: Long = COMPANY_ID,
        role: CompanyRole = CompanyRole.ADMIN,
        status: CompanyMembershipStatus = CompanyMembershipStatus.ACTIVE,
    ): CompanyMembershipResult =
        CompanyMembershipResult(
            id = 1L,
            accountId = ACCOUNT_ID,
            companyId = companyId,
            role = role,
            jobTitle = null,
            department = null,
            status = status,
            joinedAt = NOW,
            endedAt = if (status == CompanyMembershipStatus.ACTIVE) null else NOW,
            endedByAccountId = if (status == CompanyMembershipStatus.ACTIVE) null else ACCOUNT_ID + 1,
            createdAt = NOW,
            updatedAt = NOW,
        )

    private companion object {
        const val ACCOUNT_ID = 42L
        const val COMPANY_ID = 77L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-21T12:00:00+09:00")
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), NOW.offset)
    }
}
