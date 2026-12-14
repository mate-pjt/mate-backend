package kr.co.mate.mate_api.adapter.input.web.companydocument

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxItemResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxPageQuery
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxPageResult
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxQueryUseCase
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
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
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyDocumentBoxController::class)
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
class CompanyDocumentBoxControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var accessAuthenticationUseCase: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var queryUseCase: CompanyDocumentBoxQueryUseCase

    @Test
    fun `JWT가 없으면 회사 서류함 use case 전에 공통 401을 반환한다`() {
        mockMvc
            .perform(get("/api/v1/companies/$COMPANY_ID/documents"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))

        verifyNoInteractions(queryUseCase)
    }

    @Test
    fun `회사 서류함 page는 principal과 회사 경로를 사용하고 민감한 내부값 없이 no-store로 반환한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        var received: CompanyDocumentBoxPageQuery? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            PAGE
        }.`when`(queryUseCase).findPage(anyPageQuery())

        val response =
            mockMvc
                .perform(
                    get("/api/v1/companies/$COMPANY_ID/documents")
                        .param("page", "1")
                        .param("size", "20")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
                ).andExpect(status().isOk)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.totalElements").value(21))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.content[0].documentType").value("BUSINESS_REGISTRATION"))
                .andExpect(jsonPath("$.data.content[0].status").value("VERIFICATION_PENDING"))
                .andExpect(jsonPath("$.data.content[0].current").value(false))
                .andExpect(jsonPath("$.data.content[0].verificationEvidence").value(true))
                .andReturn()

        assertThat(received).isEqualTo(CompanyDocumentBoxPageQuery(42L, COMPANY_ID, 1, 20))
        assertThat(response.response.contentAsString)
            .doesNotContain("storageBucket", "storageKey", "storageVersionId", "checksum", "failureCode", "extractedFields")
    }

    @Test
    fun `page를 생략하면 기본값 0과 size 20을 use case에 전달한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())
        var received: CompanyDocumentBoxPageQuery? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            PAGE
        }.`when`(queryUseCase).findPage(anyPageQuery())

        mockMvc
            .perform(
                get("/api/v1/companies/$COMPANY_ID/documents")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
            ).andExpect(status().isOk)

        assertThat(received).isEqualTo(CompanyDocumentBoxPageQuery(42L, COMPANY_ID, 0, 20))
    }

    @Test
    fun `음수 page는 회사 서류함 use case 전에 400으로 거부한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())

        mockMvc
            .perform(
                get("/api/v1/companies/$COMPANY_ID/documents")
                    .param("page", "-1")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(queryUseCase)
    }

    @Test
    fun `0인 size는 회사 서류함 use case 전에 400으로 거부한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())

        mockMvc
            .perform(
                get("/api/v1/companies/$COMPANY_ID/documents")
                    .param("size", "0")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(queryUseCase)
    }

    @Test
    fun `100을 초과한 size는 회사 서류함 use case 전에 400으로 거부한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())

        mockMvc
            .perform(
                get("/api/v1/companies/$COMPANY_ID/documents")
                    .param("size", "101")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(queryUseCase)
    }

    @Test
    fun `0인 회사 ID는 회사 서류함 use case 전에 400으로 거부한다`() {
        doAnswer { PRINCIPAL }.`when`(accessAuthenticationUseCase).authenticate(anyAccessCommand())

        mockMvc
            .perform(
                get("/api/v1/companies/0/documents")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(queryUseCase)
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyPageQuery(): CompanyDocumentBoxPageQuery {
        any<CompanyDocumentBoxPageQuery>()
        return CompanyDocumentBoxPageQuery(1L, 1L, 0, 20)
    }

    private companion object {
        const val ACCESS_TOKEN = "header.payload.signature"
        const val COMPANY_ID = 9L
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000160")
        val VERSION_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000160")
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("30000000-0000-0000-0000-000000000160"))
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-28T15:00:00+09:00")
        val PAGE =
            CompanyDocumentBoxPageResult(
                content =
                    listOf(
                        CompanyDocumentBoxItemResult(
                            documentId = DOCUMENT_ID,
                            documentType = CompanyDocumentType.BUSINESS_REGISTRATION,
                            versionId = VERSION_ID,
                            versionNumber = 2,
                            status = CompanyDocumentVersionStatus.VERIFICATION_PENDING,
                            filename = "사업자등록증명.pdf",
                            contentType = "application/pdf",
                            sizeBytes = 1024L,
                            pageCount = 1,
                            uploaderDisplayName = "홍길동",
                            uploadedAt = NOW.minusMinutes(1),
                            modifiedAt = NOW,
                            current = false,
                            verificationEvidence = true,
                        ),
                    ),
                page = 1,
                size = 20,
                totalElements = 21L,
            )
    }
}
