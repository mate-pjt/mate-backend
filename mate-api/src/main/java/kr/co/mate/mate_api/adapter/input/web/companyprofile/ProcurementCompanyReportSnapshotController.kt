package kr.co.mate.mate_api.adapter.input.web.companyprofile

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.ProcurementCompanyReportSnapshotResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.toResponse
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.time.LocalDate
import java.util.UUID

/** 기존 internal bearer 경계에서 조달업체 보고서 multipart를 application input으로 변환한다. */
@Tag(name = "조달업체 보고서 내부 API", description = "승인된 UTF-16 TSV 보고서 snapshot ingest API")
@RestController
@RequestMapping("/api/v1/admin/procurement-company-report-snapshots")
class ProcurementCompanyReportSnapshotController(
    private val useCase: IngestProcurementCompanyReportUseCase,
) {
    /** file bytes를 메모리로 복사하지 않고 synchronous snapshot ingest를 실행한다. */
    @Operation(
        summary = "조달업체 보고서 snapshot 업로드",
        description = "보고서를 bounded streaming 처리하고 snapshot status, row·company 집계, replay 여부와 digest prefix를 반환한다.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "201", description = "snapshot 처리 또는 replay 완료"),
        ApiResponse(responseCode = "409", description = "idempotency key와 semantic fingerprint 충돌"),
        ApiResponse(responseCode = "413", description = "upload 또는 parser 처리 한도 초과"),
    )
    @PostMapping(consumes = [MediaType.MULTIPART_FORM_DATA_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun upload(
        @Parameter(description = "upload 요청 멱등 키", required = true)
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Parameter(description = "운영자가 지정한 보고서 관측일", example = "2026-02-20", required = true)
        @RequestParam snapshotDate: LocalDate,
        @Parameter(description = "공식 보고서 식별 이름", example = "UI-ADOAAA-010R", required = true)
        @RequestParam reportName: String,
        @Parameter(description = "UTF-16 BOM이 있는 TSV 내용", required = true)
        @RequestPart("file") file: MultipartFile,
    ): ResponseEntity<CommonResponse<ProcurementCompanyReportSnapshotResponse>> {
        val result =
            useCase.ingest(
                IngestProcurementCompanyReportCommand(
                    idempotencyKey = idempotencyKey,
                    reportName = reportName,
                    snapshotDate = snapshotDate,
                    uploadSource = MultipartProcurementCompanyReportUploadContent(file),
                ),
            )
        return ResponseEntity.status(HttpStatus.CREATED).body(CommonResponse.success(result.toResponse()))
    }
}
