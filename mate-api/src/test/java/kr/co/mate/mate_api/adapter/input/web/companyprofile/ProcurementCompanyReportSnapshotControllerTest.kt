package kr.co.mate.mate_api.adapter.input.web.companyprofile

import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportResult
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalExceptionHandler
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.never
import org.mockito.Mockito.reset
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.multipart.MaxUploadSizeExceededException
import java.time.LocalDate
import java.util.UUID

@WebMvcTest(ProcurementCompanyReportSnapshotController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=report-token",
        "mate.internal-api.token-required=true",
    ],
)
class ProcurementCompanyReportSnapshotControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: IngestProcurementCompanyReportUseCase

    @Autowired
    private lateinit var exceptionHandler: GlobalExceptionHandler

    @Test
    fun `admin multipart upload는 internal bearer 없이는 401이다`() {
        mockMvc
            .perform(validRequest(withBearer = false))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("C004"))

        verify(useCase, never()).ingest(anyCommand())
    }

    @Test
    fun `잘못된 internal bearer는 401이고 upload를 호출하지 않는다`() {
        mockMvc
            .perform(
                validRequest(withBearer = false)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer wrong-report-token"),
            ).andExpect(status().isUnauthorized)

        verify(useCase, never()).ingest(anyCommand())
    }

    @Test
    fun `valid internal upload는 raw field 없이 201 snapshot response를 반환한다`() {
        `when`(useCase.ingest(anyCommand())).thenReturn(successResult())

        val response =
            mockMvc
                .perform(validRequest())
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.isSuccess").value(true))
                .andExpect(jsonPath("$.data.snapshotId").value(SNAPSHOT_ID.toString()))
                .andExpect(jsonPath("$.data.status").value("PROCESSED"))
                .andExpect(jsonPath("$.data.contentDigestPrefix").value("0123456789ab"))
                .andReturn()
                .response
                .contentAsString

        assertThat(response)
            .doesNotContain("report-token", "SECRET-BUSINESS", FULL_DIGEST)
    }

    @Test
    fun `report application errors expose 400 409 and 413 contracts`() {
        assertError(ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT, 400)
        assertError(ProcurementCompanyReportErrorCode.IDEMPOTENCY_CONFLICT, 409)
        assertError(ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED, 413)
    }

    @Test
    fun `servlet multipart size exception은 413 contract다`() {
        `when`(useCase.ingest(anyCommand())).thenThrow(MaxUploadSizeExceededException(1024L))

        mockMvc
            .perform(validRequest())
            .andExpect(status().`is`(413))
            .andExpect(jsonPath("$.code").value("PROCUREMENT_REPORT_LIMIT_EXCEEDED"))
    }

    @Test
    fun `다른 multipart endpoint의 기존 generic error contract는 바꾸지 않는다`() {
        val request = MockHttpServletRequest().apply { requestURI = "/api/v1/admin/company-documents" }

        val response = exceptionHandler.handleMultipartException(MaxUploadSizeExceededException(1024L), request)

        assertThat(response.statusCode.value()).isEqualTo(500)
        assertThat(response.body?.code).isEqualTo("C006")
    }

    private fun assertError(
        errorCode: ProcurementCompanyReportErrorCode,
        statusCode: Int,
    ) {
        reset(useCase)
        `when`(useCase.ingest(anyCommand())).thenThrow(MateException(errorCode))

        mockMvc
            .perform(validRequest())
            .andExpect(status().`is`(statusCode))
            .andExpect(jsonPath("$.code").value(errorCode.code))
    }

    private fun validRequest(withBearer: Boolean = true) =
        multipart(PATH)
            .file(
                MockMultipartFile(
                    "file",
                    "../synthetic.csv",
                    "text/csv",
                    "SECRET-BUSINESS".toByteArray(),
                ),
            ).param("snapshotDate", "2026-01-01")
            .param("reportName", "UI-ADOAAA-010R")
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .also { request ->
                if (withBearer) request.header(HttpHeaders.AUTHORIZATION, "Bearer report-token")
            }

    private fun successResult() =
        IngestProcurementCompanyReportResult(
            snapshotId = SNAPSHOT_ID,
            status = ProcurementCompanyReportSnapshotStatus.PROCESSED,
            totalRowCount = 1,
            successRowCount = 1,
            failureRowCount = 0,
            duplicateRowCount = 0,
            companyCount = 1,
            contentDigestPrefix = "0123456789ab",
            replayed = false,
        )

    private fun anyCommand(): IngestProcurementCompanyReportCommand =
        any(IngestProcurementCompanyReportCommand::class.java)
            ?: IngestProcurementCompanyReportCommand(
                UUID.randomUUID(),
                "fallback",
                LocalDate.of(2026, 1, 1),
                MultipartProcurementCompanyReportUploadContent(
                    MockMultipartFile("file", "fallback.csv", "text/csv", byteArrayOf(1)),
                ),
            )

    private companion object {
        const val PATH = "/api/v1/admin/procurement-company-report-snapshots"
        val SNAPSHOT_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000056")
        const val FULL_DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
