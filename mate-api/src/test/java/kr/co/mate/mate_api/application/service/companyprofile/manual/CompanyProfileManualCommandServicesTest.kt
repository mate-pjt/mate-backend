package kr.co.mate.mate_api.application.service.companyprofile.manual

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityManualPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityManualStoredValue
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationManualPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationManualStoredValue
import kr.co.mate.mate_api.application.port.out.companyprofile.CreateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.DeleteCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCertificationManualPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class CompanyProfileManualCommandServicesTest {
    @Test
    fun `capability service는 서울 현재연도와 normalizer를 적용해 persistence command를 전달한다`() {
        val port = CapabilityPort()
        val service = CompanyCapabilityManualCommandService(membership(), port, CLOCK)

        val result =
            service.create(
                CreateCompanyCapabilityAssessmentCommand(
                    ACCOUNT_ID,
                    COMPANY_ID,
                    9L,
                    " 지반조성ㆍ포장공사업 ",
                    BigDecimal("100"),
                    2026,
                    true,
                ),
            )

        assertThat(port.created?.input?.normalizedSubjectName).isEqualTo("지반조성포장공사업")
        assertThat(
            port.created
                ?.input
                ?.values
                ?.representativeLicense,
        ).isTrue()
        assertThat(port.created?.now).isEqualTo(NOW)
        assertThat(result.provenanceType).isEqualTo(CompanyProfileValueSource.ADMIN_MANUAL)
        assertThat(result.snapshotDate).isNull()
    }

    @Test
    fun `capability invalid value는 port 호출 전 400 domain error다`() {
        val port = CapabilityPort()
        val service = CompanyCapabilityManualCommandService(membership(), port, CLOCK)

        val error =
            assertThrows<MateException> {
                service.create(
                    CreateCompanyCapabilityAssessmentCommand(ACCOUNT_ID, COMPANY_ID, 9L, "토공사", BigDecimal("1.5"), null, null),
                )
            }

        assertThat(error.errorCode).isEqualTo(CompanyProfileManualErrorCode.INVALID_CAPABILITY_INPUT)
        assertThat(port.created).isNull()
    }

    @Test
    fun `capability expectedVersion zero는 service validation을 통과해 persistence로 전달된다`() {
        val port = CapabilityPort()
        val service = CompanyCapabilityManualCommandService(membership(), port, CLOCK)

        service.update(
            UpdateCompanyCapabilityAssessmentCommand(
                ACCOUNT_ID,
                COMPANY_ID,
                ASSESSMENT_ID,
                BigDecimal("100"),
                2026,
                false,
                0L,
            ),
        )

        assertThat(port.updated?.expectedVersion).isZero()
        assertThat(port.updated?.values?.representativeLicense).isFalse()
    }

    @Test
    fun `cross company ADMIN은 capability persistence 전에 기존 membership 403이다`() {
        val port = CapabilityPort()
        val service = CompanyCapabilityManualCommandService(membership(OTHER_COMPANY_ID), port, CLOCK)

        val error =
            assertThrows<MateException> {
                service.create(
                    CreateCompanyCapabilityAssessmentCommand(ACCOUNT_ID, COMPANY_ID, 9L, "토공사", BigDecimal.ONE, null, null),
                )
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(port.created).isNull()
    }

    @Test
    fun `certification service는 explicit null을 UNKNOWN으로 저장한다`() {
        val port = CertificationPort()
        val service = CompanyCertificationManualCommandService(membership(), port, CLOCK)

        val result =
            service.update(
                UpdateCompanyPublicCertificationCommand(
                    ACCOUNT_ID,
                    COMPANY_ID,
                    ProcurementCompanyCertificationType.WOMEN_OWNED,
                    null,
                    0L,
                ),
            )

        assertThat(port.updated?.status).isEqualTo(CompanyProfileCertificationStatus.UNKNOWN)
        assertThat(result.source).isEqualTo(CompanyProfileValueSource.ADMIN_MANUAL)
        assertThat(result.confirmedAt).isEqualTo(NOW)
    }

    @Test
    fun `cross company ADMIN은 certification persistence 전에 기존 membership 403이다`() {
        val port = CertificationPort()
        val service = CompanyCertificationManualCommandService(membership(OTHER_COMPANY_ID), port, CLOCK)

        val error =
            assertThrows<MateException> {
                service.update(
                    UpdateCompanyPublicCertificationCommand(
                        ACCOUNT_ID,
                        COMPANY_ID,
                        ProcurementCompanyCertificationType.WOMEN_OWNED,
                        true,
                        0L,
                    ),
                )
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(port.updated).isNull()
    }

    private class CapabilityPort : CompanyCapabilityManualPersistencePort {
        var created: CreateCompanyCapabilityManualPersistenceCommand? = null
        var updated: UpdateCompanyCapabilityManualPersistenceCommand? = null

        override fun create(command: CreateCompanyCapabilityManualPersistenceCommand): CompanyCapabilityManualStoredValue {
            created = command
            return STORED_CAPABILITY
        }

        override fun update(command: UpdateCompanyCapabilityManualPersistenceCommand): CompanyCapabilityManualStoredValue {
            updated = command
            return STORED_CAPABILITY
        }

        override fun delete(command: DeleteCompanyCapabilityManualPersistenceCommand) = Unit
    }

    private class CertificationPort : CompanyCertificationManualPersistencePort {
        var updated: UpdateCompanyCertificationManualPersistenceCommand? = null

        override fun update(command: UpdateCompanyCertificationManualPersistenceCommand): CompanyCertificationManualStoredValue {
            updated = command
            return CompanyCertificationManualStoredValue(command.type, command.status, 1L, command.now)
        }
    }

    private fun membership(companyId: Long = COMPANY_ID): CompanyMembershipQueryUseCase =
        object : CompanyMembershipQueryUseCase {
            override fun findActive(accountId: Long): CompanyMembershipResult = result(companyId)

            override fun requireRole(
                accountId: Long,
                requiredRole: CompanyRole,
            ): CompanyMembershipResult = result(companyId)
        }

    private fun result(companyId: Long) =
        CompanyMembershipResult(
            1L,
            ACCOUNT_ID,
            companyId,
            CompanyRole.ADMIN,
            null,
            null,
            CompanyMembershipStatus.ACTIVE,
            NOW,
            null,
            null,
            NOW,
            NOW,
        )

    private companion object {
        const val ACCOUNT_ID = 41L
        const val COMPANY_ID = 77L
        const val OTHER_COMPANY_ID = 78L
        val ASSESSMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000010")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-15T01:00:00Z"), ZoneOffset.UTC)
        val STORED_CAPABILITY =
            CompanyCapabilityManualStoredValue(ASSESSMENT_ID, 1L, "토공사", BigDecimal("100"), 2026, null, NOW)
    }
}
