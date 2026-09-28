package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.AcceptCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CancelCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptanceUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptedResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyDetailUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationContextResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationDeliveryResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationHandoffResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationManagementUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPreviewUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CreateCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.DeclineCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.PreviewCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.ResendCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.ResumeCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.UpdateCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseCookie
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyMembershipInvitationController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, AuthenticationCorsConfiguration::class, UserApiSecurityConfiguration::class)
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
class CompanyMembershipInvitationControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var queryUseCase: CompanyMembershipInvitationCompanyQueryUseCase

    @MockitoBean
    private lateinit var detailUseCase: CompanyMembershipInvitationCompanyDetailUseCase

    @MockitoBean
    private lateinit var managementUseCase: CompanyMembershipInvitationManagementUseCase

    @MockitoBean
    private lateinit var previewUseCase: CompanyMembershipInvitationPreviewUseCase

    @MockitoBean
    private lateinit var acceptanceUseCase: CompanyMembershipInvitationAcceptanceUseCase

    @MockitoBean
    private lateinit var cookieWriter: CompanyMembershipInvitationHandoffCookieWriter

    @Test
    fun `anonymous preview returns public context and handoff only as HttpOnly cookie`() {
        doAnswer { handoffResult() }.`when`(previewUseCase).preview(anyPreview())
        doAnswer {
            ResponseCookie
                .from(CompanyMembershipInvitationHandoffCookieWriter.COOKIE_NAME, "handoff-raw")
                .httpOnly(true)
                .sameSite("Lax")
                .path(CompanyMembershipInvitationHandoffCookieWriter.COOKIE_PATH)
                .build()
        }.`when`(cookieWriter).write("handoff-raw", NOW.plusMinutes(15))

        mockMvc
            .perform(
                post("/api/v1/company-membership-invitations/preview")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"token":"abcdefghijklmnopqrstuvwxyz0123456789"}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.companyName").value("메이트"))
            .andExpect(jsonPath("$.data.emailMatched").doesNotExist())
            .andExpect(content().string(not(containsString("handoff-raw"))))
            .andExpect(content().string(not(containsString("abcdefghijklmnopqrstuvwxyz0123456789"))))
        assertThat(PreviewCompanyMembershipInvitationCommand("abcdefghijklmnopqrstuvwxyz0123456789").toString())
            .doesNotContain("abcdefghijklmnopqrstuvwxyz0123456789")
    }

    @Test
    fun `resume requires authentication while preview remains public`() {
        mockMvc
            .perform(post("/api/v1/company-membership-invitations/resume"))
            .andExpect(status().isUnauthorized)

        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer { handoffResult().context.copy(emailMatched = true, canAccept = true) }
            .`when`(acceptanceUseCase)
            .resume(anyResume())
        mockMvc
            .perform(
                post("/api/v1/company-membership-invitations/resume")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .cookie(jakarta.servlet.http.Cookie(CompanyMembershipInvitationHandoffCookieWriter.COOKIE_NAME, "handoff-raw")),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.emailMatched").value(true))
            .andExpect(jsonPath("$.data.canAccept").value(true))
        assertThat(ResumeCompanyMembershipInvitationCommand(PRINCIPAL.accountId, "handoff-raw").toString())
            .doesNotContain("handoff-raw")
    }

    @Test
    fun `manager create response exposes delivery metadata but never the raw invitation token`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer { invitationResult() }.`when`(managementUseCase).create(anyCreate())

        mockMvc
            .perform(
                post("/api/v1/companies/2/membership-invitations")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {
                          "email":"invitee@example.com",
                          "inviteeDisplayName":"초대자",
                          "representative":false,
                          "positionId":3,
                          "preset":"VIEWER",
                          "extraPermissionCodes":[],
                          "message":"함께 일해요"
                        }
                        """.trimIndent(),
                    ),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.delivery.version").value(1))
            .andExpect(jsonPath("$.data.delivery.status").value("PENDING"))
            .andExpect(content().string(not(containsString("token"))))
    }

    @Test
    fun `manager query edit cancel and resend endpoints bind the complete invitation lifecycle`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer {
            CompanyMembershipInvitationPageResult(
                listOf(invitationResult()),
                CompanyMembershipInvitationCapabilities(true, true, true, true),
                0,
                20,
                1L,
            )
        }.`when`(queryUseCase).findPage(anyPageQuery())
        doAnswer { invitationResult() }.`when`(detailUseCase).get(anyDetailQuery())
        doAnswer { invitationResult().copy(version = 2L) }.`when`(managementUseCase).update(anyUpdate())
        doAnswer {
            val current = invitationResult()
            current.copy(status = CompanyMembershipInvitationStatus.CANCELED, version = 2L)
        }.`when`(managementUseCase)
            .cancel(anyCancel())
        doAnswer { invitationResult().copy(version = 2L) }.`when`(managementUseCase).resend(anyResend())

        mockMvc
            .perform(
                get("/api/v1/companies/2/membership-invitations?page=0&size=20")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.content[0].invitationId").value(4))
            .andExpect(jsonPath("$.data.totalElements").value(1))
        mockMvc
            .perform(
                get("/api/v1/companies/2/membership-invitations/4")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.invitationId").value(4))
        mockMvc
            .perform(
                patch("/api/v1/companies/2/membership-invitations/4")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {
                          "expectedVersion":1,
                          "inviteeDisplayName":"수정된 초대자",
                          "representative":false,
                          "positionId":3,
                          "preset":"VIEWER",
                          "extraPermissionCodes":[],
                          "message":"수정된 메시지"
                        }
                        """.trimIndent(),
                    ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.version").value(2))
        mockMvc
            .perform(
                delete("/api/v1/companies/2/membership-invitations/4?expectedVersion=1")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("CANCELED"))
        mockMvc
            .perform(
                post("/api/v1/companies/2/membership-invitations/4/resend")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"expectedVersion":1}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.version").value(2))
    }

    @Test
    fun `accept and decline clear the one time handoff cookie`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer {
            CompanyMembershipInvitationAcceptedResult(
                4L,
                9L,
                2L,
                CompanyMembershipInvitationPositionResult(3L, "사원"),
                CompanyRole.VIEWER,
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER).toSet(),
            )
        }.`when`(acceptanceUseCase).accept(anyAccept())
        doAnswer {
            val current = handoffResult().context
            current.copy(emailMatched = true, canAccept = false)
        }.`when`(acceptanceUseCase)
            .decline(anyDecline())
        doAnswer {
            ResponseCookie
                .from(CompanyMembershipInvitationHandoffCookieWriter.COOKIE_NAME, "")
                .path(CompanyMembershipInvitationHandoffCookieWriter.COOKIE_PATH)
                .maxAge(0)
                .build()
        }.`when`(cookieWriter).clear()

        mockMvc
            .perform(
                post("/api/v1/company-membership-invitations/acceptance")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .cookie(jakarta.servlet.http.Cookie(CompanyMembershipInvitationHandoffCookieWriter.COOKIE_NAME, "handoff-raw"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"expectedVersion":1}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")))
            .andExpect(jsonPath("$.data.membershipId").value(9))
        mockMvc
            .perform(
                post("/api/v1/company-membership-invitations/decline")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .cookie(jakarta.servlet.http.Cookie(CompanyMembershipInvitationHandoffCookieWriter.COOKIE_NAME, "handoff-raw"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"expectedVersion":1}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")))
            .andExpect(jsonPath("$.data.canAccept").value(false))
    }

    private fun handoffResult() =
        CompanyMembershipInvitationHandoffResult(
            CompanyMembershipInvitationContextResult(
                invitationId = 4L,
                companyId = 2L,
                companyName = "메이트",
                companyBusinessNumber = "1234567890",
                inviteeDisplayName = "초대자",
                representative = false,
                position = CompanyMembershipInvitationPositionResult(3L, "사원"),
                role = CompanyRole.VIEWER,
                permissions = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER).toSet(),
                message = null,
                version = 1L,
                expiresAt = NOW.plusDays(7),
                emailMatched = null,
                canAccept = false,
            ),
            "handoff-raw",
            NOW.plusMinutes(15),
        )

    private fun invitationResult() =
        CompanyMembershipInvitationResult(
            invitationId = 4L,
            companyId = 2L,
            companyName = "메이트",
            companyBusinessNumber = "1234567890",
            invitedEmail = "invitee@example.com",
            inviteeDisplayName = "초대자",
            registeredAccount = false,
            representative = false,
            position = CompanyMembershipInvitationPositionResult(3L, "사원"),
            role = CompanyRole.VIEWER,
            permissions = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER).toSet(),
            message = "함께 일해요",
            status = CompanyMembershipInvitationStatus.PENDING,
            version = 1L,
            expiresAt = NOW.plusDays(7),
            delivery = CompanyMembershipInvitationDeliveryResult(1L, CompanyMembershipInvitationMailStatus.PENDING),
            createdAt = NOW,
            updatedAt = NOW,
            completedAt = null,
        )

    private fun anyPreview(): PreviewCompanyMembershipInvitationCommand {
        any<PreviewCompanyMembershipInvitationCommand>()
        return PreviewCompanyMembershipInvitationCommand(
            "placeholder-token-placeholder-token",
        )
    }

    private fun anyResume(): ResumeCompanyMembershipInvitationCommand {
        any<ResumeCompanyMembershipInvitationCommand>()
        return ResumeCompanyMembershipInvitationCommand(
            1L,
            "placeholder",
        )
    }

    private fun anyCreate(): CreateCompanyMembershipInvitationCommand {
        any<CreateCompanyMembershipInvitationCommand>()
        return CreateCompanyMembershipInvitationCommand(
            1L,
            2L,
            "placeholder@example.com",
            "placeholder",
            false,
            3L,
            null,
            CompanyPermissionPreset.VIEWER,
            emptyList(),
            null,
        )
    }

    private fun anyPageQuery(): CompanyMembershipInvitationCompanyPageQuery {
        any<CompanyMembershipInvitationCompanyPageQuery>()
        return CompanyMembershipInvitationCompanyPageQuery(1L, 2L, 0, 20)
    }

    private fun anyDetailQuery(): CompanyMembershipInvitationCompanyDetailQuery {
        any<CompanyMembershipInvitationCompanyDetailQuery>()
        return CompanyMembershipInvitationCompanyDetailQuery(1L, 2L, 4L)
    }

    private fun anyUpdate(): UpdateCompanyMembershipInvitationCommand {
        any<UpdateCompanyMembershipInvitationCommand>()
        return UpdateCompanyMembershipInvitationCommand(1L, 2L, 4L, 1L, "placeholder", false, 3L, null, null, emptyList(), null)
    }

    private fun anyCancel(): CancelCompanyMembershipInvitationCommand {
        any<CancelCompanyMembershipInvitationCommand>()
        return CancelCompanyMembershipInvitationCommand(1L, 2L, 4L, 1L)
    }

    private fun anyResend(): ResendCompanyMembershipInvitationCommand {
        any<ResendCompanyMembershipInvitationCommand>()
        return ResendCompanyMembershipInvitationCommand(1L, 2L, 4L, 1L)
    }

    private fun anyAccept(): AcceptCompanyMembershipInvitationCommand {
        any<AcceptCompanyMembershipInvitationCommand>()
        return AcceptCompanyMembershipInvitationCommand(1L, "placeholder", 1L)
    }

    private fun anyDecline(): DeclineCompanyMembershipInvitationCommand {
        any<DeclineCompanyMembershipInvitationCommand>()
        return DeclineCompanyMembershipInvitationCommand(1L, "placeholder", 1L)
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val PRINCIPAL = AccountPrincipal(1L, UUID.fromString("00000000-0000-0000-0000-000000000150"))
    }
}
