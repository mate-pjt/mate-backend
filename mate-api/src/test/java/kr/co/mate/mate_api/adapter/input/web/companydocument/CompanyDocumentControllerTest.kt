package kr.co.mate.mate_api.adapter.input.web.companydocument

import kr.co.mate.mate_api.adapter.input.web.companydocument.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companydocument.BusinessRegistrationFieldsResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentAccessTicketResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentProcessingResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentVersionResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompleteCompanyDocumentUploadUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentResult
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentVersionCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentVersionUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentCommand
import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentResult
import kr.co.mate.mate_api.application.port.input.companydocument.DeleteCompanyDocumentUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentProcessingCommand
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentProcessingUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentVersionsCommand
import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentVersionsUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.GetInProgressCompanyDocumentUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.IssueCompanyDocumentAccessTicketCommand
import kr.co.mate.mate_api.application.port.input.companydocument.IssueCompanyDocumentAccessTicketUseCase
import kr.co.mate.mate_api.application.port.input.companydocument.RetryCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.input.companydocument.RetryCompanyDocumentOcrResult
import kr.co.mate.mate_api.application.port.input.companydocument.RetryCompanyDocumentOcrUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.RetryBusinessRegistrationVerificationCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RetryBusinessRegistrationVerificationResult
import kr.co.mate.mate_api.application.port.input.companyregistration.RetryBusinessRegistrationVerificationUseCase
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentAccessPurpose
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyDocumentController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=operations-token",
        "mate.internal-api.token-required=true",
        "mate.auth.http.frontend-origin=https://app.mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://app.mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=true",
    ],
)
class CompanyDocumentControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var accessAuthenticationUseCase: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var createUseCase: CreateCompanyDocumentUseCase

    @MockitoBean
    private lateinit var createVersionUseCase: CreateCompanyDocumentVersionUseCase

    @MockitoBean
    private lateinit var completeUploadUseCase: CompleteCompanyDocumentUploadUseCase

    @MockitoBean
    private lateinit var getProcessingUseCase: GetCompanyDocumentProcessingUseCase

    @MockitoBean
    private lateinit var getInProgressUseCase: GetInProgressCompanyDocumentUseCase

    @MockitoBean
    private lateinit var getVersionsUseCase: GetCompanyDocumentVersionsUseCase

    @MockitoBean
    private lateinit var issueAccessTicketUseCase: IssueCompanyDocumentAccessTicketUseCase

    @MockitoBean
    private lateinit var retryOcrUseCase: RetryCompanyDocumentOcrUseCase

    @MockitoBean
    private lateinit var retryVerificationUseCase: RetryBusinessRegistrationVerificationUseCase

    @MockitoBean
    private lateinit var deleteUseCase: DeleteCompanyDocumentUseCase

    @Test
    fun `JWT가 없으면 회사 문서 생성 use case 전에 공통 401을 반환한다`() {
        mockMvc
            .perform(
                post("/api/v1/company-documents")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REQUEST),
            ).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))

        verifyNoInteractions(createUseCase)
    }

    @Test
    fun `ACTIVE JWT Account와 UUID 멱등 header는 UPLOAD_READY 티켓을 201 CommonResponse로 받는다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        var received: CreateCompanyDocumentCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RESULT
        }.`when`(createUseCase).create(anyCreateCommand())

        mockMvc
            .perform(
                post("/api/v1/company-documents")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REQUEST),
            ).andExpect(status().isCreated)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
            .andExpect(header().string("Referrer-Policy", "no-referrer"))
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.documentId").value(DOCUMENT_ID.toString()))
            .andExpect(jsonPath("$.data.versionId").value(VERSION_ID.toString()))
            .andExpect(jsonPath("$.data.versionNumber").value(1))
            .andExpect(jsonPath("$.data.status").value("UPLOAD_READY"))
            .andExpect(jsonPath("$.data.upload.method").value("PUT"))
            .andExpect(jsonPath("$.data.upload.url").value(PRESIGNED_URL))
            .andExpect(jsonPath("$.data.upload.headers['Content-Type']").value("application/pdf"))
            .andExpect(jsonPath("$.data.upload.headers['x-amz-checksum-sha256']").value(CHECKSUM_BASE64))
            .andExpect(jsonPath("$.data.upload.expiresAt").value("2026-08-12T21:10:00+09:00"))
            .andExpect(jsonPath("$.data.sessionExpiresAt").value("2026-08-12T21:30:00+09:00"))
            .andExpect(content().string(containsString(PRESIGNED_URL)))

        assertThat(received?.accountId).isEqualTo(42L)
        assertThat(received?.idempotencyKey).isEqualTo(UUID.fromString(IDEMPOTENCY_KEY))
        assertThat(received?.upload?.originalFilename).isEqualTo("document.pdf")
        assertThat(RESULT.toResponse().toString()).doesNotContain(PRESIGNED_URL, CHECKSUM_BASE64)
        assertThat(RESULT.toResponse().upload.toString()).doesNotContain(PRESIGNED_URL, CHECKSUM_BASE64)
    }

    @Test
    fun `잘못된 멱등 key는 회사 문서 생성 use case 전에 400으로 거부한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())

        mockMvc
            .perform(
                post("/api/v1/company-documents")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", "not-a-uuid")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REQUEST),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(createUseCase)
    }

    @Test
    fun `blank 파일명은 회사 문서 생성 use case 전에 400으로 거부한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        val invalidRequest = REQUEST.replace("document.pdf", "   ")

        mockMvc
            .perform(
                post("/api/v1/company-documents")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(invalidRequest),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(createUseCase)
    }

    @Test
    fun `브라우저 preflight는 Authorization Content-Type Idempotency-Key를 허용한다`() {
        mockMvc
            .perform(
                options("/api/v1/company-documents")
                    .header(HttpHeaders.ORIGIN, "https://app.mate.example")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, HttpMethod.POST.name())
                    .header(
                        HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                        "${HttpHeaders.AUTHORIZATION},${HttpHeaders.CONTENT_TYPE},Idempotency-Key",
                    ),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://app.mate.example"))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString("Idempotency-Key")))
    }

    @Test
    fun `교체 version 생성은 경로 document와 current 기준을 사용하고 no-store 201을 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        var received: CreateCompanyDocumentVersionCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RESULT.copy(versionNumber = 2)
        }.`when`(createVersionUseCase).create(anyCreateVersionCommand())

        mockMvc
            .perform(
                post("/api/v1/company-documents/$DOCUMENT_ID/versions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(REPLACEMENT_REQUEST),
            ).andExpect(status().isCreated)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(header().string("Referrer-Policy", "no-referrer"))
            .andExpect(jsonPath("$.data.versionNumber").value(2))
            .andExpect(jsonPath("$.data.upload.url").value(PRESIGNED_URL))

        assertThat(received)
            .isEqualTo(
                CreateCompanyDocumentVersionCommand(
                    42L,
                    DOCUMENT_ID,
                    VERSION_ID,
                    UUID.fromString(IDEMPOTENCY_KEY),
                    RESULT_UPLOAD,
                ),
            )
    }

    @Test
    fun `JWT가 없으면 회사 문서 삭제 use case 전에 공통 401을 반환한다`() {
        mockMvc
            .perform(delete("/api/v1/company-documents/$DOCUMENT_ID"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))

        verifyNoInteractions(deleteUseCase)
    }

    @Test
    fun `ACTIVE JWT Account의 문서 삭제는 principal만 사용해 no-store 200을 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        var received: DeleteCompanyDocumentCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            DeleteCompanyDocumentResult(DELETED_AT, PURGE_AT, verificationRevoked = true)
        }.`when`(deleteUseCase).delete(anyDeleteCommand())

        mockMvc
            .perform(
                delete("/api/v1/company-documents/$DOCUMENT_ID")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
            ).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(header().string("Referrer-Policy", "no-referrer"))
            .andExpect(jsonPath("$.data.deletedAt").value("2026-08-13T12:00:00+09:00"))
            .andExpect(jsonPath("$.data.purgeAt").value("2026-09-12T12:00:00+09:00"))
            .andExpect(jsonPath("$.data.verificationRevoked").value(true))

        assertThat(received).isEqualTo(DeleteCompanyDocumentCommand(42L, DOCUMENT_ID))
    }

    @Test
    fun `JWT가 없으면 업로드 완료 use case 전에 공통 401을 반환한다`() {
        mockMvc
            .perform(post("/api/v1/company-documents/$DOCUMENT_ID/versions/$VERSION_ID/upload-completions"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))

        verifyNoInteractions(completeUploadUseCase)
    }

    @Test
    fun `ACTIVE JWT Account의 업로드 완료는 저장소 정보 없이 OCR_PENDING을 202로 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        var received: CompleteCompanyDocumentUploadCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            CompleteCompanyDocumentUploadResult(DOCUMENT_ID, VERSION_ID, 1, CompanyDocumentVersionStatus.OCR_PENDING)
        }.`when`(completeUploadUseCase).complete(anyCompleteCommand())

        val response =
            mockMvc
                .perform(
                    post("/api/v1/company-documents/$DOCUMENT_ID/versions/$VERSION_ID/upload-completions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
                ).andExpect(status().isAccepted)
                .andExpect(jsonPath("$.isSuccess").value(true))
                .andExpect(jsonPath("$.data.documentId").value(DOCUMENT_ID.toString()))
                .andExpect(jsonPath("$.data.versionId").value(VERSION_ID.toString()))
                .andExpect(jsonPath("$.data.versionNumber").value(1))
                .andExpect(jsonPath("$.data.status").value("OCR_PENDING"))
                .andReturn()

        assertThat(received).isEqualTo(CompleteCompanyDocumentUploadCommand(42L, DOCUMENT_ID, VERSION_ID))
        assertThat(response.response.contentAsString)
            .doesNotContain("storageBucket", "storageKey", "storageVersionId", "checksum", "private-bucket", "private-key")
    }

    @Test
    fun `ACTIVE JWT Account는 소유 문서의 OCR 성공 상태와 증명서 필드를 polling한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        var received: GetCompanyDocumentProcessingCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            CompanyDocumentProcessingResult(
                DOCUMENT_ID,
                VERSION_ID,
                1,
                CompanyDocumentType.BUSINESS_REGISTRATION,
                CompanyDocumentVersionStatus.OCR_SUCCEEDED,
                null,
                false,
                null,
                null,
                OffsetDateTime.parse("2026-08-13T12:00:00+09:00"),
                BusinessRegistrationFieldsResult(
                    "1234567891",
                    "주식회사 테스트",
                    "테스트대표",
                    "20200101",
                    "서울특별시 중구 세종대로 110",
                ),
                verificationEvidence = true,
            )
        }.`when`(getProcessingUseCase).get(anyGetProcessingCommand())

        val response =
            mockMvc
                .perform(
                    get("/api/v1/company-documents/$DOCUMENT_ID")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
                ).andExpect(status().isOk)
                .andExpect(jsonPath("$.data.status").value("OCR_SUCCEEDED"))
                .andExpect(jsonPath("$.data.verificationEvidence").value(true))
                .andExpect(jsonPath("$.data.extractedFields.businessNumber").value("1234567891"))
                .andExpect(jsonPath("$.data.extractedFields.companyName").value("주식회사 테스트"))
                .andExpect(jsonPath("$.data.extractedFields.representativeName").value("테스트대표"))
                .andExpect(jsonPath("$.data.extractedFields.openingDate").value("20200101"))
                .andExpect(jsonPath("$.data.extractedFields.businessAddress").value("서울특별시 중구 세종대로 110"))
                .andReturn()

        assertThat(received).isEqualTo(GetCompanyDocumentProcessingCommand(42L, DOCUMENT_ID))
        assertThat(response.response.contentAsString)
            .doesNotContain("storageBucket", "storageKey", "storageVersionId", "checksum", "confidence")
    }

    @Test
    fun `진행 중인 서류 조회는 로그인한 계정만으로 찾고 없으면 본문 없는 204를 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        doAnswer {
            CompanyDocumentProcessingResult(
                DOCUMENT_ID,
                VERSION_ID,
                1,
                CompanyDocumentType.BUSINESS_REGISTRATION,
                CompanyDocumentVersionStatus.UPLOAD_READY,
                null,
                false,
                null,
                null,
                OffsetDateTime.parse("2026-08-13T12:00:00+09:00"),
                null,
            )
        }.`when`(getInProgressUseCase).getInProgress(42L)
        val request = get("/api/v1/company-documents/in-progress")

        mockMvc
            .perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", containsString("no-store")))
            .andExpect(jsonPath("$.data.documentId").value(DOCUMENT_ID.toString()))
            .andExpect(jsonPath("$.data.status").value("UPLOAD_READY"))
        verifyNoInteractions(getProcessingUseCase)

        doAnswer { null }.`when`(getInProgressUseCase).getInProgress(42L)
        mockMvc
            .perform(request)
            .andExpect(status().isNoContent)
            .andExpect(content().string(""))
    }

    @Test
    fun `JWT가 없으면 진행 중인 서류를 찾기 전에 공통 401을 반환한다`() {
        mockMvc
            .perform(get("/api/v1/company-documents/in-progress"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))

        verifyNoInteractions(getInProgressUseCase)
    }

    @Test
    fun `회사 확인을 기다리는 개인 서류의 나라장터 번호는 판독값과 구분해 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        doAnswer {
            CompanyDocumentProcessingResult(
                documentId = DOCUMENT_ID,
                versionId = VERSION_ID,
                versionNumber = 1,
                documentType = CompanyDocumentType.BUSINESS_REGISTRATION,
                status = CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED,
                failureCode = null,
                canRetry = false,
                retryExpiresAt = null,
                proposalId = UUID.randomUUID(),
                updatedAt = OffsetDateTime.parse("2026-08-13T12:00:00+09:00"),
                extractedFields = BusinessRegistrationFieldsResult("1234567891", "테스트", "테스트대표", "20200101", "서울특별시 중구"),
                proposedTelephoneNumber = "02-0000-0000",
            )
        }.`when`(getProcessingUseCase).get(anyGetProcessingCommand())

        mockMvc
            .perform(
                get("/api/v1/company-documents/$DOCUMENT_ID")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.proposedTelephoneNumber").value("02-0000-0000"))
            .andExpect(jsonPath("$.data.extractedFields.proposedTelephoneNumber").doesNotExist())
    }

    @Test
    fun `legacy OCR 성공 row에 회사 기본정보가 없으면 polling은 409를 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        doAnswer { throw MateException(CompanyDocumentErrorCode.VERSION_CONFLICT) }
            .`when`(getProcessingUseCase)
            .get(anyGetProcessingCommand())

        mockMvc
            .perform(
                get("/api/v1/company-documents/$DOCUMENT_ID")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("COMPANY_DOCUMENT_VERSION_CONFLICT"))
    }

    @Test
    fun `ACTIVE JWT Account의 OCR 수동 재시도는 principal과 멱등 키를 사용해 202를 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        var received: RetryCompanyDocumentOcrCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RetryCompanyDocumentOcrResult(DOCUMENT_ID, VERSION_ID, 1, CompanyDocumentVersionStatus.OCR_PENDING)
        }.`when`(retryOcrUseCase).retry(anyRetryCommand())

        mockMvc
            .perform(
                post("/api/v1/company-documents/$DOCUMENT_ID/versions/$VERSION_ID/ocr-attempts")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY),
            ).andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.documentId").value(DOCUMENT_ID.toString()))
            .andExpect(jsonPath("$.data.versionId").value(VERSION_ID.toString()))
            .andExpect(jsonPath("$.data.status").value("OCR_PENDING"))

        assertThat(received)
            .isEqualTo(
                RetryCompanyDocumentOcrCommand(
                    42L,
                    DOCUMENT_ID,
                    VERSION_ID,
                    UUID.fromString(IDEMPOTENCY_KEY),
                ),
            )
    }

    @Test
    fun `ACTIVE JWT Account의 공식검증 수동 재시도는 OCR을 거치지 않고 202를 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        var received: RetryBusinessRegistrationVerificationCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RetryBusinessRegistrationVerificationResult(
                DOCUMENT_ID,
                VERSION_ID,
                CompanyDocumentVersionStatus.VERIFICATION_PENDING,
            )
        }.`when`(retryVerificationUseCase).retry(anyVerificationRetryCommand())

        mockMvc
            .perform(
                post("/api/v1/company-documents/$DOCUMENT_ID/versions/$VERSION_ID/verification-attempts")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .header("Idempotency-Key", IDEMPOTENCY_KEY),
            ).andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.documentId").value(DOCUMENT_ID.toString()))
            .andExpect(jsonPath("$.data.versionId").value(VERSION_ID.toString()))
            .andExpect(jsonPath("$.data.status").value("VERIFICATION_PENDING"))

        assertThat(received)
            .isEqualTo(
                RetryBusinessRegistrationVerificationCommand(
                    42L,
                    DOCUMENT_ID,
                    VERSION_ID,
                    UUID.fromString(IDEMPOTENCY_KEY),
                ),
            )
        verifyNoInteractions(retryOcrUseCase)
    }

    @Test
    fun `ACTIVE member는 OCR 원문 없는 version metadata history를 조회한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        doAnswer {
            listOf(
                CompanyDocumentVersionResult(
                    VERSION_ID,
                    "document.pdf",
                    "application/pdf",
                    1024,
                    1,
                    1,
                    42L,
                    null,
                    OffsetDateTime.parse("2026-08-13T11:00:00+09:00"),
                    OffsetDateTime.parse("2026-08-13T12:00:00+09:00"),
                    null,
                    null,
                    CompanyDocumentVersionStatus.VERIFIED,
                    null,
                    true,
                ),
            )
        }.`when`(getVersionsUseCase).get(anyVersionsCommand())

        val body =
            mockMvc
                .perform(
                    get("/api/v1/company-documents/$DOCUMENT_ID/versions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
                ).andExpect(status().isOk)
                .andExpect(jsonPath("$.data[0].versionNumber").value(1))
                .andExpect(jsonPath("$.data[0].contentType").value("application/pdf"))
                .andReturn()
                .response.contentAsString

        assertThat(body).doesNotContain(
            "businessNumber",
            "representativeName",
            "openingDate",
            "storageBucket",
            "storageKey",
            "storageVersionId",
            "checksum",
            "confidence",
        )
    }

    @Test
    fun `DOWNLOAD access ticket은 URL을 응답하지만 진단 문자열에서는 redaction한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        val result = CompanyDocumentAccessTicketResult(PRESIGNED_URL, OffsetDateTime.parse("2026-08-13T12:02:00+09:00"))
        doAnswer { result }.`when`(issueAccessTicketUseCase).issue(anyAccessTicketCommand())

        mockMvc
            .perform(
                post("/api/v1/company-documents/$DOCUMENT_ID/versions/$VERSION_ID/access-tickets")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"purpose":"DOWNLOAD"}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(header().string("Referrer-Policy", "no-referrer"))
            .andExpect(jsonPath("$.data.url").value(PRESIGNED_URL))

        assertThat(result.toString()).doesNotContain(PRESIGNED_URL)
    }

    @Test
    fun `알 수 없는 access purpose는 use case 전에 400으로 거부한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())

        mockMvc
            .perform(
                post("/api/v1/company-documents/$DOCUMENT_ID/versions/$VERSION_ID/access-tickets")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"purpose":"SHARE"}"""),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(issueAccessTicketUseCase)
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyCreateCommand(): CreateCompanyDocumentCommand {
        any<CreateCompanyDocumentCommand>()
        return CreateCompanyDocumentCommand(1L, UUID.randomUUID(), RESULT_UPLOAD)
    }

    private fun anyCompleteCommand(): CompleteCompanyDocumentUploadCommand {
        any<CompleteCompanyDocumentUploadCommand>()
        return CompleteCompanyDocumentUploadCommand(1L, UUID.randomUUID(), UUID.randomUUID())
    }

    private fun anyCreateVersionCommand(): CreateCompanyDocumentVersionCommand {
        any<CreateCompanyDocumentVersionCommand>()
        return CreateCompanyDocumentVersionCommand(1L, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), RESULT_UPLOAD)
    }

    private fun anyDeleteCommand(): DeleteCompanyDocumentCommand {
        any<DeleteCompanyDocumentCommand>()
        return DeleteCompanyDocumentCommand(1L, UUID.randomUUID())
    }

    private fun anyGetProcessingCommand(): GetCompanyDocumentProcessingCommand {
        any<GetCompanyDocumentProcessingCommand>()
        return GetCompanyDocumentProcessingCommand(1L, UUID.randomUUID())
    }

    private fun anyRetryCommand(): RetryCompanyDocumentOcrCommand {
        any<RetryCompanyDocumentOcrCommand>()
        return RetryCompanyDocumentOcrCommand(1L, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
    }

    private fun anyVerificationRetryCommand(): RetryBusinessRegistrationVerificationCommand {
        any<RetryBusinessRegistrationVerificationCommand>()
        return RetryBusinessRegistrationVerificationCommand(1L, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
    }

    private fun anyVersionsCommand(): GetCompanyDocumentVersionsCommand {
        any<GetCompanyDocumentVersionsCommand>()
        return GetCompanyDocumentVersionsCommand(1L, UUID.randomUUID())
    }

    private fun anyAccessTicketCommand(): IssueCompanyDocumentAccessTicketCommand {
        any<IssueCompanyDocumentAccessTicketCommand>()
        return IssueCompanyDocumentAccessTicketCommand(
            1L,
            UUID.randomUUID(),
            UUID.randomUUID(),
            CompanyDocumentAccessPurpose.PREVIEW,
        )
    }

    private companion object {
        const val ACCESS_TOKEN = "header.payload.signature"
        const val IDEMPOTENCY_KEY = "00000000-0000-0000-0000-000000000074"
        const val CHECKSUM_BASE64 = "ASNFZ4mrze8BI0VniavN7wEjRWeJq83vASNFZ4mrze8="
        const val PRESIGNED_URL = "https://storage.example/presigned-secret"
        const val REQUEST =
            """{"documentType":"BUSINESS_REGISTRATION","originalFilename":"document.pdf","contentType":"application/pdf","sizeBytes":1024,"sha256":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"}"""
        const val REPLACEMENT_REQUEST =
            """{"replacesVersionId":"20000000-0000-0000-0000-000000000074","originalFilename":"document.pdf","contentType":"application/pdf","sizeBytes":1024,"sha256":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"}"""
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000074")
        val VERSION_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000074")
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("30000000-0000-0000-0000-000000000074"))
        val DELETED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-13T12:00:00+09:00")
        val PURGE_AT: OffsetDateTime = DELETED_AT.plusDays(30)
        val RESULT_UPLOAD =
            kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload.of(
                "BUSINESS_REGISTRATION",
                "document.pdf",
                "application/pdf",
                1024,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            )
        val RESULT =
            CreateCompanyDocumentResult(
                DOCUMENT_ID,
                VERSION_ID,
                1,
                CompanyDocumentVersionStatus.UPLOAD_READY,
                CompanyDocumentUploadTicket(
                    "PUT",
                    PRESIGNED_URL,
                    mapOf("Content-Type" to "application/pdf", "x-amz-checksum-sha256" to CHECKSUM_BASE64),
                    OffsetDateTime.parse("2026-08-12T21:10:00+09:00"),
                ),
                OffsetDateTime.parse("2026-08-12T21:30:00+09:00"),
            )
    }
}
