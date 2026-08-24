package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunCommand
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepPersistencePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileEnrichmentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.RecordingCompanyAuthorization
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class CompanyProfileEnrichmentRunAuthorizationTest {
    @Test
    fun `company lock 실패는 authorization과 run persistence 전에 404다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID)
        val runPort = mock(CompanyProfileEnrichmentRunPersistencePort::class.java)
        val stepPort = mock(CompanyProfileEnrichmentStepPersistencePort::class.java)
        val queryPort = mock(CompanyProfileEnrichmentQueryPort::class.java)
        val service =
            CompanyProfileEnrichmentRunService(
                CompanyMutationLockPort { false },
                authorization,
                runPort,
                stepPort,
                queryPort,
                CLOCK,
            )

        val error =
            assertThrows<MateException> {
                service.create(CreateCompanyProfileAdminRefreshRunCommand(ACCOUNT_ID, COMPANY_ID, UUID.randomUUID()))
            }

        assertThat(error.errorCode).isEqualTo(CompanyProfileEnrichmentErrorCode.RUN_NOT_FOUND)
        assertThat(authorization.calls).isEmpty()
        verifyNoInteractions(runPort, stepPort, queryPort)
    }

    @Test
    fun `refresh leaf가 거부되면 run query와 write를 시작하지 않는다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID, denied = true)
        val runPort = mock(CompanyProfileEnrichmentRunPersistencePort::class.java)
        val stepPort = mock(CompanyProfileEnrichmentStepPersistencePort::class.java)
        val queryPort = mock(CompanyProfileEnrichmentQueryPort::class.java)
        val service =
            CompanyProfileEnrichmentRunService(
                CompanyMutationLockPort { true },
                authorization,
                runPort,
                stepPort,
                queryPort,
                CLOCK,
            )

        val error =
            assertThrows<MateException> {
                service.create(CreateCompanyProfileAdminRefreshRunCommand(ACCOUNT_ID, COMPANY_ID, UUID.randomUUID()))
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(authorization.calls.single().permission)
            .isEqualTo(CompanyPermission.COMPANY_INFORMATION_REFRESH_REQUEST)
        verifyNoInteractions(runPort, stepPort, queryPort)
    }

    private companion object {
        const val ACCOUNT_ID = 17L
        const val COMPANY_ID = 19L
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-25T00:00:00Z"), ZoneOffset.UTC)
    }
}
