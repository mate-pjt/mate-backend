package kr.co.mate.mate_api.adapter.input.web.companydocument

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.companydocument.request.CompanyDocumentAccessTicketRequest
import kr.co.mate.mate_api.adapter.input.web.companydocument.request.CreateCompanyDocumentRequest
import kr.co.mate.mate_api.adapter.input.web.companydocument.request.CreateCompanyDocumentVersionRequest
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.CompanyDocumentAccessTicketResponse
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.CompanyDocumentProcessingResponse
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.CompanyDocumentVersionResponse
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.CompleteCompanyDocumentUploadResponse
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.CreateCompanyDocumentResponse
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.DeleteCompanyDocumentResponse
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.RetryBusinessRegistrationVerificationResponse
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.RetryCompanyDocumentOcrResponse
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentVersionCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentVersionUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentCommand
import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentProcessingCommand
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentProcessingUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentVersionsCommand
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentVersionsUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.GetInProgressCompanyDocumentUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.IssueCompanyDocumentAccessTicketCommand
import kr.co.mate.mate_api.application.port.input.companydocument.IssueCompanyDocumentAccessTicketUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.RetryCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.input.companydocument.RetryCompanyDocumentOcrUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.RetryBusinessRegistrationVerificationCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RetryBusinessRegistrationVerificationUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** ACTIVE JWT Account가 사업자등록증 direct upload session을 만들고 업로드 완료를 확정하는 사용자 API다. */
@RestController
@RequestMapping("/api/v1/company-documents")
class CompanyDocumentController(
    private val createUseCase: CreateCompanyDocumentUseCase,
    private val createVersionUseCase: CreateCompanyDocumentVersionUseCase,
    private val completeUploadUseCase: CompleteCompanyDocumentUploadUseCase,
    private val getProcessingUseCase: GetCompanyDocumentProcessingUseCase,
    private val getInProgressUseCase: GetInProgressCompanyDocumentUseCase,
    private val getVersionsUseCase: GetCompanyDocumentVersionsUseCase,
    private val issueAccessTicketUseCase: IssueCompanyDocumentAccessTicketUseCase,
    private val retryOcrUseCase: RetryCompanyDocumentOcrUseCase,
    private val retryVerificationUseCase: RetryBusinessRegistrationVerificationUseCase,
    private val deleteUseCase: DeleteCompanyDocumentUseCase,
) {
    /** request의 Account 식별자는 받지 않고 인증 principal과 UUID 멱등 header만 신뢰해 201로 반환한다. */
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun create(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody request: CreateCompanyDocumentRequest,
    ): ResponseEntity<CommonResponse<CreateCompanyDocumentResponse>> {
        val result =
            createUseCase.create(
                CreateCompanyDocumentCommand(
                    accountId = principal.accountId,
                    idempotencyKey = idempotencyKey,
                    upload = request.toUpload(),
                ),
            )
        return ResponseEntity
            .status(HttpStatus.CREATED)
            .header("Cache-Control", "no-store")
            .header("Referrer-Policy", "no-referrer")
            .body(CommonResponse.success(result.toResponse()))
    }

    /** 권한 있는 Account가 current version을 기준으로 단일 replacement candidate를 만든다. */
    @PostMapping(
        "/{documentId}/versions",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun createVersion(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable documentId: UUID,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody request: CreateCompanyDocumentVersionRequest,
    ): ResponseEntity<CommonResponse<CreateCompanyDocumentResponse>> {
        val result =
            createVersionUseCase.create(
                CreateCompanyDocumentVersionCommand(
                    accountId = principal.accountId,
                    documentId = documentId,
                    replacesVersionId = request.replacesVersionId,
                    idempotencyKey = idempotencyKey,
                    upload = request.toUpload(),
                ),
            )
        return ResponseEntity
            .status(HttpStatus.CREATED)
            .header("Cache-Control", "no-store")
            .header("Referrer-Policy", "no-referrer")
            .body(CommonResponse.success(result.toResponse()))
    }

    /** 인증 principal의 소유 범위에서 업로드 object를 검증하고 OCR_PENDING 결과를 202로 반환한다. */
    @PostMapping(
        "/{documentId}/versions/{versionId}/upload-completions",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun completeUpload(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable documentId: UUID,
        @PathVariable versionId: UUID,
    ): ResponseEntity<CommonResponse<CompleteCompanyDocumentUploadResponse>> {
        val result =
            completeUploadUseCase.complete(
                CompleteCompanyDocumentUploadCommand(principal.accountId, documentId, versionId),
            )
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(CommonResponse.success(result.toResponse()))
    }

    /** 서류 ID를 잃은 계정이 자기의 회사 연결 전 서류를 찾는다. 없으면 본문 없는 204로 반환한다. */
    @GetMapping("/in-progress", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getInProgress(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<CompanyDocumentProcessingResponse>> {
        val result = getInProgressUseCase.getInProgress(principal.accountId) ?: return ResponseEntity.noContent().build()
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    /** 미귀속 owner 또는 귀속 회사 ACTIVE member가 current version 상태와 허용된 metadata를 조회한다. */
    @GetMapping("/{documentId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getProcessing(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable documentId: UUID,
    ): ResponseEntity<CommonResponse<CompanyDocumentProcessingResponse>> {
        val result = getProcessingUseCase.get(GetCompanyDocumentProcessingCommand(principal.accountId, documentId))
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    @GetMapping("/{documentId}/versions", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getVersions(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable documentId: UUID,
    ): ResponseEntity<CommonResponse<List<CompanyDocumentVersionResponse>>> {
        val result = getVersionsUseCase.get(GetCompanyDocumentVersionsCommand(principal.accountId, documentId))
        return ResponseEntity.ok(CommonResponse.success(result.map { it.toResponse() }))
    }

    /** 권한 있는 Account가 문서 metadata를 30일 보존하는 논리 삭제를 요청한다. */
    @DeleteMapping("/{documentId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun delete(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable documentId: UUID,
    ): ResponseEntity<CommonResponse<DeleteCompanyDocumentResponse>> {
        val result = deleteUseCase.delete(DeleteCompanyDocumentCommand(principal.accountId, documentId))
        return ResponseEntity
            .ok()
            .header("Cache-Control", "no-store")
            .header("Referrer-Policy", "no-referrer")
            .body(CommonResponse.success(result.toResponse()))
    }

    @PostMapping(
        "/{documentId}/versions/{versionId}/access-tickets",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun issueAccessTicket(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable documentId: UUID,
        @PathVariable versionId: UUID,
        @Valid @RequestBody request: CompanyDocumentAccessTicketRequest,
    ): ResponseEntity<CommonResponse<CompanyDocumentAccessTicketResponse>> {
        val result =
            issueAccessTicketUseCase.issue(
                IssueCompanyDocumentAccessTicketCommand(principal.accountId, documentId, versionId, request.purpose),
            )
        return ResponseEntity
            .ok()
            .header("Cache-Control", "no-store")
            .header("Referrer-Policy", "no-referrer")
            .body(CommonResponse.success(result.toResponse()))
    }

    /** 자동 재시도를 소진한 동일 object에 새 OCR generation을 만들어 202로 반환한다. */
    @PostMapping(
        "/{documentId}/versions/{versionId}/ocr-attempts",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun retryOcr(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable documentId: UUID,
        @PathVariable versionId: UUID,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
    ): ResponseEntity<CommonResponse<RetryCompanyDocumentOcrResponse>> {
        val result =
            retryOcrUseCase.retry(
                RetryCompanyDocumentOcrCommand(principal.accountId, documentId, versionId, idempotencyKey),
            )
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(CommonResponse.success(result.toResponse()))
    }

    /** OCR을 다시 실행하지 않고 같은 판독 결과의 국세청·나라장터 검증 generation만 재시작한다. */
    @PostMapping(
        "/{documentId}/versions/{versionId}/verification-attempts",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun retryVerification(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable documentId: UUID,
        @PathVariable versionId: UUID,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
    ): ResponseEntity<CommonResponse<RetryBusinessRegistrationVerificationResponse>> {
        val result =
            retryVerificationUseCase.retry(
                RetryBusinessRegistrationVerificationCommand(
                    principal.accountId,
                    documentId,
                    versionId,
                    idempotencyKey,
                ),
            )
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(CommonResponse.success(result.toResponse()))
    }
}
