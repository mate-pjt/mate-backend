package kr.co.mate.mate_api.adapter.input.web.companymembership

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPermissionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPositionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberResult
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionResult
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyMembershipController::class)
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
class CompanyMembershipControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var teamQuery: CompanyTeamMemberQueryUseCase

    @MockitoBean
    private lateinit var commands: CompanyMembershipCommandUseCase

    @MockitoBean
    private lateinit var currentPermissions: CurrentCompanyPermissionQueryUseCase

    @Test
    fun `current membership permission endpoint returns effective leaf codes`() {
        givenAuthentication()
        doAnswer {
            check(it.getArgument<CurrentCompanyPermissionQuery>(0) == CurrentCompanyPermissionQuery(1L, 2L))
            CurrentCompanyPermissionResult(
                3L,
                2L,
                listOf(CompanyPermission.COMPANY_INFORMATION_VIEW, CompanyPermission.COMPANY_MEMBER_LIST_VIEW),
            )
        }.`when`(currentPermissions).getCurrentPermissions(anyCurrentPermissionQuery())

        mockMvc
            .perform(
                get("/api/v1/companies/2/memberships/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.membershipId").value(3))
            .andExpect(jsonPath("$.data.companyId").value(2))
            .andExpect(jsonPath("$.data.permissionCodes[0]").value("COMPANY_INFORMATION_VIEW"))
            .andExpect(jsonPath("$.data.permissionCodes[1]").value("COMPANY_MEMBER_LIST_VIEW"))
            .andExpect(header().string("Cache-Control", "no-store"))
    }

    @Test
    fun `team page and detail expose common and row capabilities from application results`() {
        givenAuthentication()
        doAnswer {
            CompanyTeamMemberPageResult(
                listOf(member()),
                0,
                20,
                1L,
                CompanyTeamCapabilities(true, true, false),
            )
        }.`when`(teamQuery).findPage(anyPageQuery())
        doAnswer { member() }.`when`(teamQuery).get(anyDetailQuery())

        mockMvc
            .perform(get("/api/v1/companies/2/members").header(HttpHeaders.AUTHORIZATION, "Bearer token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.capabilities.canInvite").value(true))
            .andExpect(jsonPath("$.data.content[0].contactEmail").value("contact@example.com"))
            .andExpect(jsonPath("$.data.content[0].lastLoginAt").value("2026-08-26T00:00:00Z"))
            .andExpect(jsonPath("$.data.content[0].capabilities.canChangePermissions").value(true))
        mockMvc
            .perform(get("/api/v1/companies/2/members/3").header(HttpHeaders.AUTHORIZATION, "Bearer token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.membershipId").value(3))
    }

    @ParameterizedTest
    @CsvSource("1992-02-29,01000000000", "1992-02-29,NULL", "NULL,01000000000", "NULL,NULL", nullValues = ["NULL"])
    fun `list and detail serialize both optional keys including null`(
        date: String?,
        phone: String?,
    ) {
        givenAuthentication()
        val result = member().copy(birthDate = date?.let(LocalDate::parse), mobilePhone = phone)
        doAnswer { CompanyTeamMemberPageResult(listOf(result), 0, 20, 1L, CompanyTeamCapabilities(false, false, false)) }
            .`when`(teamQuery)
            .findPage(anyPageQuery())
        doAnswer { result }.`when`(teamQuery).get(anyDetailQuery())

        val listJson =
            mockMvc
                .perform(get("/api/v1/companies/2/members").header(HttpHeaders.AUTHORIZATION, "Bearer token"))
                .andExpect(status().isOk)
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn()
                .response.contentAsString
        val detailJson =
            mockMvc
                .perform(get("/api/v1/companies/2/members/3").header(HttpHeaders.AUTHORIZATION, "Bearer token"))
                .andExpect(status().isOk)
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn()
                .response.contentAsString
        val listRow =
            objectMapper
                .readTree(listJson)
                .path("data")
                .path("content")
                .get(0)
        val detailRow = objectMapper.readTree(detailJson).path("data")
        assertThat(detailRow).isEqualTo(listRow)
        assertThat(listRow.has("birthDate")).isTrue()
        assertThat(listRow.has("mobilePhone")).isTrue()
        if (date == null) {
            assertThat(listRow.path("birthDate").isNull).isTrue()
        } else {
            assertThat(listRow.path("birthDate").asText()).isEqualTo(date)
        }
        if (phone == null) {
            assertThat(listRow.path("mobilePhone").isNull).isTrue()
        } else {
            assertThat(listRow.path("mobilePhone").asText()).isEqualTo(phone)
        }
    }

    @Test
    fun `permission mutation binds optimistic version and returns the persisted membership state`() {
        givenAuthentication()
        doAnswer { membershipResult() }.`when`(commands).changePermissions(anyPermissionCommand())

        mockMvc
            .perform(
                patch("/api/v1/company-memberships/3/permissions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"expectedVersion":1,"permissionCodes":["COMPANY_INFORMATION_VIEW","COMPANY_MEMBER_LIST_VIEW"]}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.version").value(2))
            .andExpect(jsonPath("$.data.role").value("VIEWER"))
    }

    @Test
    fun `position self demotion removal and leave endpoints bind the existing membership commands`() {
        givenAuthentication()
        doAnswer {
            check(
                it.getArgument<CompanyMembershipPositionChangeCommand>(0) ==
                    CompanyMembershipPositionChangeCommand(1L, 3L, 1L, 5L),
            )
            membershipResult()
        }.`when`(commands).changePosition(anyPositionCommand())
        doAnswer {
            check(
                it.getArgument<CompanyMembershipSelfDemotionCommand>(0) ==
                    CompanyMembershipSelfDemotionCommand(
                        1L,
                        3L,
                        1L,
                        listOf("COMPANY_INFORMATION_VIEW"),
                        5L,
                    ),
            )
            membershipResult()
        }.`when`(commands).selfDemote(anySelfDemotionCommand())
        doAnswer {
            check(
                it.getArgument<CompanyMembershipRemoveCommand>(0) == CompanyMembershipRemoveCommand(1L, 3L, 1L),
            )
            membershipResult()
        }.`when`(commands).remove(anyRemoveCommand())
        doAnswer {
            check(
                it.getArgument<CompanyMembershipLeaveCommand>(0) == CompanyMembershipLeaveCommand(1L, 3L, 1L),
            )
            membershipResult()
        }.`when`(commands).leave(anyLeaveCommand())

        mockMvc
            .perform(
                patch("/api/v1/company-memberships/3/position")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"expectedVersion":1,"positionId":5}"""),
            ).andExpect(status().isOk)
        mockMvc
            .perform(
                post("/api/v1/company-memberships/3/self-demotion")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"expectedVersion":1,"permissionCodes":["COMPANY_INFORMATION_VIEW"],"positionId":5}""",
                    ),
            ).andExpect(status().isOk)
        mockMvc
            .perform(
                delete("/api/v1/company-memberships/3")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .queryParam("expectedVersion", "1"),
            ).andExpect(status().isOk)
        mockMvc
            .perform(
                post("/api/v1/company-memberships/3/leave")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"expectedVersion":1}"""),
            ).andExpect(status().isOk)
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun member() =
        CompanyTeamMemberResult(
            3L,
            4L,
            "팀원",
            "contact@example.com",
            null,
            LocalDate.parse("1992-02-29"),
            "01000000000",
            5L,
            "사원",
            CompanyPositionType.CUSTOM,
            CompanyRole.VIEWER,
            setOf(CompanyPermission.COMPANY_INFORMATION_VIEW, CompanyPermission.COMPANY_MEMBER_LIST_VIEW),
            NOW.minusDays(1),
            NOW,
            1L,
            CompanyTeamMemberCapabilities(true, true, true, false, false),
        )

    private fun membershipResult() =
        CompanyMembershipResult(
            3L,
            4L,
            2L,
            CompanyRole.VIEWER,
            5L,
            "사원",
            CompanyPositionType.CUSTOM,
            setOf(CompanyPermission.COMPANY_INFORMATION_VIEW, CompanyPermission.COMPANY_MEMBER_LIST_VIEW),
            2L,
            CompanyMembershipStatus.ACTIVE,
            NOW.minusDays(1),
            null,
            null,
            NOW.minusDays(1),
            NOW,
        )

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyPageQuery(): CompanyTeamMemberPageQuery {
        any<CompanyTeamMemberPageQuery>()
        return CompanyTeamMemberPageQuery(1L, 2L, 0, 20)
    }

    private fun anyDetailQuery(): CompanyTeamMemberDetailQuery {
        any<CompanyTeamMemberDetailQuery>()
        return CompanyTeamMemberDetailQuery(1L, 2L, 3L)
    }

    private fun anyPermissionCommand(): CompanyMembershipPermissionChangeCommand {
        any<CompanyMembershipPermissionChangeCommand>()
        return CompanyMembershipPermissionChangeCommand(1L, 3L, 1L, emptyList())
    }

    private fun anyPositionCommand(): CompanyMembershipPositionChangeCommand {
        any<CompanyMembershipPositionChangeCommand>()
        return CompanyMembershipPositionChangeCommand(1L, 3L, 1L, 5L)
    }

    private fun anySelfDemotionCommand(): CompanyMembershipSelfDemotionCommand {
        any<CompanyMembershipSelfDemotionCommand>()
        return CompanyMembershipSelfDemotionCommand(1L, 3L, 1L, emptyList(), 5L)
    }

    private fun anyRemoveCommand(): CompanyMembershipRemoveCommand {
        any<CompanyMembershipRemoveCommand>()
        return CompanyMembershipRemoveCommand(1L, 3L, 1L)
    }

    private fun anyCurrentPermissionQuery(): CurrentCompanyPermissionQuery {
        any<CurrentCompanyPermissionQuery>()
        return CurrentCompanyPermissionQuery(1L, 2L)
    }

    private fun anyLeaveCommand(): CompanyMembershipLeaveCommand {
        any<CompanyMembershipLeaveCommand>()
        return CompanyMembershipLeaveCommand(1L, 3L, 1L)
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val PRINCIPAL = AccountPrincipal(1L, UUID.fromString("00000000-0000-0000-0000-000000000150"))
    }
}
