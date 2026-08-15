package kr.co.mate.mate_api.application.service.companyprofile.projection

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileReportProjectionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportResult
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportProjectionSourcePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportProjectionSourceResult
import kr.co.mate.mate_api.global.exception.CompanyProfileProjectionErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

class ProjectCompanyProfileFromReportServiceTest {
    private val transactionService = mock(ProjectCompanyProfileFromReportTransactionService::class.java)

    @Test
    fun `authoritative source는 immutable candidate를 company transaction에 그대로 위임한다`() {
        val source = authoritative()
        val expected = ProjectCompanyProfileFromReportResult(CompanyProfileReportProjectionOutcome.PROJECTED, 2, 3, 4)
        `when`(transactionService.project(COMPANY_ID, source)).thenReturn(expected)
        val service = service(ProcurementCompanyReportProjectionSourcePort { _, _ -> source })

        val result = service.project(COMMAND)

        assertThat(result).isSameAs(expected)
        verify(transactionService).project(COMPANY_ID, source)
    }

    @Test
    fun `authoritative snapshot에 exact company가 없으면 benign skip result를 반환한다`() {
        val service =
            service(
                ProcurementCompanyReportProjectionSourcePort { _, _ ->
                    ProcurementCompanyReportProjectionSourceResult.CompanyNotFound
                },
            )

        val result = service.project(COMMAND)

        assertThat(result).isEqualTo(
            ProjectCompanyProfileFromReportResult(
                CompanyProfileReportProjectionOutcome.COMPANY_NOT_FOUND,
                initialValueCount = 0,
                provenanceCount = 0,
                proposalItemCount = 0,
            ),
        )
        verifyNoInteractions(transactionService)
    }

    @Test
    fun `non-authoritative snapshot은 typed error이고 company transaction을 시작하지 않는다`() {
        val service =
            service(
                ProcurementCompanyReportProjectionSourcePort { _, _ ->
                    ProcurementCompanyReportProjectionSourceResult.NotAuthoritative
                },
            )

        val error = assertThrows<MateException> { service.project(COMMAND) }

        assertThat(error.errorCode).isEqualTo(CompanyProfileProjectionErrorCode.SNAPSHOT_NOT_AUTHORITATIVE)
        verifyNoInteractions(transactionService)
    }

    private fun service(sourcePort: ProcurementCompanyReportProjectionSourcePort) =
        ProjectCompanyProfileFromReportService(sourcePort, transactionService)

    private fun authoritative() =
        ProcurementCompanyReportProjectionSourceResult.Authoritative(
            snapshotId = SNAPSHOT_ID,
            snapshotDate = LocalDate.of(2026, 8, 14),
            processedAt = NOW,
            capabilities = emptyList(),
            certifications = emptyList(),
        )

    private companion object {
        const val COMPANY_ID = 71L
        val SNAPSHOT_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000741")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T01:00:00Z")
        val COMMAND = ProjectCompanyProfileFromReportCommand(SNAPSHOT_ID, COMPANY_ID)
    }
}
