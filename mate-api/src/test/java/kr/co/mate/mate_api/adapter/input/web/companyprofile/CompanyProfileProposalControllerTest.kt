package kr.co.mate.mate_api.adapter.input.web.companyprofile

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileBasicInformationValueResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileChangeProposalItemResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileChangeProposalPageResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileChangeProposalResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalConflictReason
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalDecisionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalSourceResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalSourceType
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalTargetResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalValueResult
import kr.co.mate.mate_api.application.port.input.companyprofile.DecideCompanyProfileChangeProposalCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.DecideCompanyProfileChangeProposalUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileChangeProposalsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileChangeProposalsUseCase
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyProfileProposalController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, AuthenticationCorsConfiguration::class, UserApiSecurityConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=operations-token",
        "mate.internal-api.token-required=true",
        "mate.auth.http.frontend-origin=https://app.mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=true",
    ],
)
class CompanyProfileProposalControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var queryUseCase: GetCompanyProfileChangeProposalsUseCase

    @MockitoBean
    private lateinit var decisionUseCase: DecideCompanyProfileChangeProposalUseCase

    @Test
    fun `JWT가 없으면 proposal API는 401이고 use case를 호출하지 않는다`() {
        mockMvc
            .perform(get(PATH))
            .andExpect(status().isUnauthorized)

        verifyNoInteractions(queryUseCase, decisionUseCase)
    }

    @Test
    fun `GET은 omitted status와 size 2를 전달하고 no-store다`() {
        givenAuthentication()
        doAnswer { PAGE }.`when`(queryUseCase).get(anyQuery())

        mockMvc
            .perform(authenticated(get(PATH)))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.items[0].proposalId").value(PROPOSAL_ID.toString()))
            .andExpect(jsonPath("$.data.items[0].source.type").value("G2B_REPORT"))
    }

    @Test
    fun `GET 증명서 ADD proposal은 null current와 허용된 문서 provenance만 반환한다`() {
        givenAuthentication()
        doAnswer { CompanyProfileChangeProposalPageResult(listOf(CERTIFICATE_PROPOSAL), 0, 2, 1L, 1) }
            .`when`(queryUseCase)
            .get(anyQuery())

        mockMvc
            .perform(authenticated(get(PATH)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].source.type").value("BUSINESS_REGISTRATION_CERTIFICATE"))
            .andExpect(jsonPath("$.data.items[0].source.documentId").value(DOCUMENT_ID.toString()))
            .andExpect(jsonPath("$.data.items[0].source.documentVersionId").value(DOCUMENT_VERSION_ID.toString()))
            .andExpect(jsonPath("$.data.items[0].source.versionNumber").value(2))
            .andExpect(jsonPath("$.data.items[0].source.issueDate").value("2026-08-19"))
            .andExpect(jsonPath("$.data.items[0].items[0].target.basicField").value("COMPANY_NAME"))
            .andExpect(jsonPath("$.data.items[0].items[0].action").value("ADD"))
            .andExpect(jsonPath("$.data.items[0].items[0].beforeValue").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].items[0].afterValue.basicInformation.value").value("새 회사"))
            .andExpect(jsonPath("$.data.items[0].items[0].currentValue").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].source.sourceOcrResultId").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].source.ocrResultId").doesNotExist())
            .andExpect(content().string(not(containsString("storageBucket"))))
            .andExpect(content().string(not(containsString("storageKey"))))
            .andExpect(content().string(not(containsString("RAW 회사"))))
    }

    @Test
    fun `409는 typed reason과 최신 proposal state를 data로 반환한다`() {
        givenAuthentication()
        doAnswer {
            CompanyProfileProposalDecisionOutcome.Conflict(
                CompanyProfileProposalConflictReason.TARGET_STALE,
                PROPOSAL.copy(version = 3L),
            )
        }.`when`(decisionUseCase).decide(anyDecision())

        mockMvc
            .perform(
                authenticated(post("$PATH/$PROPOSAL_ID/decisions"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(decisionBody(1)),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.data.conflictReason").value("TARGET_STALE"))
            .andExpect(jsonPath("$.data.proposal.version").value(3))
    }

    @Test
    fun `decision 101건은 400이고 use case를 호출하지 않는다`() {
        givenAuthentication()

        mockMvc
            .perform(
                authenticated(post("$PATH/$PROPOSAL_ID/decisions"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(decisionBody(101)),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(decisionUseCase)
    }

    private fun decisionBody(count: Int): String =
        (1..count).joinToString(prefix = "{\"items\":[", postfix = "]}") { index ->
            "{\"itemId\":\"${UUID(0L, index.toLong())}\",\"decision\":\"REJECT\",\"expectedVersion\":1}"
        }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccess())
    }

    private fun authenticated(builder: org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder) =
        builder.header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")

    private fun anyAccess(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyQuery(): GetCompanyProfileChangeProposalsCommand {
        any<GetCompanyProfileChangeProposalsCommand>()
        return GetCompanyProfileChangeProposalsCommand(1L, 1L, null, 0, 2)
    }

    private fun anyDecision(): DecideCompanyProfileChangeProposalCommand {
        any<DecideCompanyProfileChangeProposalCommand>()
        return DecideCompanyProfileChangeProposalCommand(1L, 1L, PROPOSAL_ID, emptyList())
    }

    private companion object {
        const val TOKEN = "header.payload.signature"
        const val PATH = "/api/v1/companies/77/profile-change-proposals"
        val PROPOSAL_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000011")
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000012")
        val DOCUMENT_VERSION_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000013")
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("20000000-0000-0000-0000-000000000011"))
        val PROPOSAL =
            CompanyProfileChangeProposalResult(
                proposalId = PROPOSAL_ID,
                status = CompanyProfileProposalStatus.PENDING,
                version = 1L,
                source =
                    CompanyProfileProposalSourceResult(
                        CompanyProfileProposalSourceType.G2B_REPORT,
                        UUID.fromString("30000000-0000-0000-0000-000000000011"),
                        LocalDate.of(2026, 2, 20),
                        null,
                    ),
                detectedAt = OffsetDateTime.parse("2026-08-15T00:00:00Z"),
                items = emptyList(),
            )
        val PAGE = CompanyProfileChangeProposalPageResult(listOf(PROPOSAL), 0, 2, 1L, 1)
        val CERTIFICATE_PROPOSAL =
            CompanyProfileChangeProposalResult(
                proposalId = PROPOSAL_ID,
                status = CompanyProfileProposalStatus.PENDING,
                version = 1L,
                source =
                    CompanyProfileProposalSourceResult(
                        type = CompanyProfileProposalSourceType.BUSINESS_REGISTRATION_CERTIFICATE,
                        snapshotId = null,
                        snapshotDate = null,
                        runId = null,
                        documentId = DOCUMENT_ID,
                        documentVersionId = DOCUMENT_VERSION_ID,
                        versionNumber = 2,
                        issueDate = LocalDate.of(2026, 8, 19),
                    ),
                detectedAt = OffsetDateTime.parse("2026-08-20T00:00:00Z"),
                items =
                    listOf(
                        CompanyProfileChangeProposalItemResult(
                            itemId = UUID.fromString("10000000-0000-0000-0000-000000000014"),
                            version = 1L,
                            fieldType = CompanyProfileProposalFieldType.BASIC_INFORMATION,
                            industryItemType = null,
                            action = CompanyProfileChangeAction.ADD,
                            status = CompanyProfileProposalItemStatus.PENDING,
                            target =
                                CompanyProfileProposalTargetResult.BasicInformation(
                                    CompanyProfileBasicInformationField.COMPANY_NAME,
                                ),
                            beforeValue = null,
                            afterValue = basicValue("새 회사"),
                            currentTargetVersion = 0L,
                            currentValue = null,
                            decidedAt = null,
                        ),
                    ),
            )

        private fun basicValue(value: String) =
            CompanyProfileProposalValueResult.BasicInformation(CompanyProfileBasicInformationValueResult(value))
    }
}
