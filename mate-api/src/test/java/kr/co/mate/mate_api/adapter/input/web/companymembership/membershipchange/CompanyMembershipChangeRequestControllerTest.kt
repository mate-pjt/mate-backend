package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeCreateOutcome
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestsQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestsUseCase
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangePositionSnapshot
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestDecision
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.junit.jupiter.api.Test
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyMembershipChangeRequestController::class)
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
class CompanyMembershipChangeRequestControllerTest {
    @Autowired private lateinit var mockMvc: MockMvc

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean private lateinit var creates: CreateCompanyMembershipChangeRequestUseCase

    @MockitoBean private lateinit var lists: GetCompanyMembershipChangeRequestsUseCase

    @MockitoBean private lateinit var details: GetCompanyMembershipChangeRequestUseCase

    @MockitoBean private lateinit var decisions: DecideCompanyMembershipChangeRequestUseCase

    @MockitoBean private lateinit var cancellations: CancelCompanyMembershipChangeRequestUseCase

    @Test
    fun `create uses principal and distinguishes created and reused with no-store`() {
        givenAuthentication()
        val command = CreateCompanyMembershipChangeRequestCommand(1L, 3L, 1L, KEY, CompanyMembershipChangeKind.REMOVE)
        doAnswer {
            check(it.getArgument<CreateCompanyMembershipChangeRequestCommand>(0) == command)
            CreateCompanyMembershipChangeRequestResult(CompanyMembershipChangeCreateOutcome.CREATED, result())
        }.`when`(creates).create(match(command))
        mockMvc
            .perform(
                post("/api/v1/company-memberships/3/change-requests")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"requestKey":"$KEY","expectedMembershipVersion":1,"kind":"REMOVE"}"""),
            ).andExpect(status().isCreated)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.outcome").value("CREATED"))
            .andExpect(jsonPath("$.data.request.targetMembershipId").value(3))
            .andExpect(jsonPath("$.data.request.proposedMembershipStatus").value("REMOVED"))
            .andExpect(jsonPath("$.data.request.issuerPermissions").doesNotExist())
        doAnswer {
            CreateCompanyMembershipChangeRequestResult(CompanyMembershipChangeCreateOutcome.REUSED, result())
        }.`when`(creates).create(match(command))
        mockMvc
            .perform(
                post("/api/v1/company-memberships/3/change-requests")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"requestKey":"$KEY","expectedMembershipVersion":1,"kind":"REMOVE"}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.outcome").value("REUSED"))
    }

    @Test
    fun `no change returns actual membership without pending request`() {
        givenAuthentication()
        val command = CreateCompanyMembershipChangeRequestCommand(1L, 3L, 1L, KEY, CompanyMembershipChangeKind.POSITION, 5L)
        val membership =
            CompanyMembershipResult(
                3L,
                1L,
                2L,
                CompanyRole.VIEWER,
                5L,
                "사원",
                CompanyPositionType.CUSTOM,
                setOf(CompanyPermission.COMPANY_INFORMATION_VIEW),
                1L,
                CompanyMembershipStatus.ACTIVE,
                NOW,
                null,
                null,
                NOW,
                NOW,
            )
        doAnswer { CreateCompanyMembershipChangeRequestResult(CompanyMembershipChangeCreateOutcome.NO_CHANGE, membership = membership) }
            .`when`(creates)
            .create(match(command))
        mockMvc
            .perform(
                post("/api/v1/company-memberships/3/change-requests")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(
                        MediaType.APPLICATION_JSON,
                    ).content("""{"requestKey":"$KEY","expectedMembershipVersion":1,"kind":"POSITION","positionId":5}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.outcome").value("NO_CHANGE"))
            .andExpect(jsonPath("$.data.request").doesNotExist())
            .andExpect(jsonPath("$.data.membership.membershipId").value(3))
            .andExpect(jsonPath("$.data.membership.version").value(1))
    }

    @Test
    fun `kind payload UUID version pagination and authentication are validated`() {
        mockMvc.perform(get("/api/v1/me/membership-change-requests")).andExpect(status().isUnauthorized)
        givenAuthentication()
        for (payload in listOf(
            """{"requestKey":"invalid","expectedMembershipVersion":1,"kind":"REMOVE"}""",
            """{"requestKey":"$KEY","expectedMembershipVersion":0,"kind":"REMOVE"}""",
            """{"requestKey":"$KEY","expectedMembershipVersion":1,"kind":"REMOVE","positionId":9}""",
            """{"requestKey":"$KEY","expectedMembershipVersion":1,"kind":"POSITION"}""",
        )) {
            mockMvc
                .perform(
                    post("/api/v1/company-memberships/3/change-requests")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload),
                ).andExpect(status().isBadRequest)
        }
        mockMvc
            .perform(get("/api/v1/me/membership-change-requests?size=101").header(HttpHeaders.AUTHORIZATION, "Bearer token"))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `company and personal pages bind distinct scope and filters`() {
        givenAuthentication()
        val companyQuery = CompanyMembershipChangeRequestsQuery(1L, 2L, 3L, CompanyMembershipChangeRequestStatus.PENDING, 1, 10)
        doAnswer {
            check(it.getArgument<CompanyMembershipChangeRequestsQuery>(0) == companyQuery)
            CompanyMembershipChangeRequestPageResult(listOf(result()), 1, 10, 11, 2)
        }.`when`(lists).findCompanyPage(match(companyQuery))
        mockMvc
            .perform(
                get("/api/v1/companies/2/membership-change-requests?page=1&size=10&membershipId=3&status=PENDING")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token"),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.totalElements").value(11))
            .andExpect(jsonPath("$.data.totalPages").value(2))
        val myQuery = CompanyMembershipChangeRequestsQuery(1L)
        doAnswer {
            check(it.getArgument<CompanyMembershipChangeRequestsQuery>(0) == myQuery)
            CompanyMembershipChangeRequestPageResult(emptyList(), 0, 20, 0, 0)
        }.`when`(lists).findMyPage(match(myQuery))
        mockMvc
            .perform(get("/api/v1/me/membership-change-requests").header(HttpHeaders.AUTHORIZATION, "Bearer token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.content").isEmpty)
    }

    @Test
    fun `detail decision and cancellation bind principal key and version`() {
        givenAuthentication()
        val query = GetCompanyMembershipChangeRequestQuery(1L, 9L)
        doAnswer {
            check(it.getArgument<GetCompanyMembershipChangeRequestQuery>(0) == query)
            result()
        }.`when`(details).get(match(query))
        mockMvc
            .perform(get("/api/v1/company-membership-change-requests/9").header(HttpHeaders.AUTHORIZATION, "Bearer token"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        val command = DecideCompanyMembershipChangeRequestCommand(1L, 9L, 1L, KEY, CompanyMembershipChangeRequestDecision.ACCEPT)
        doAnswer {
            check(it.getArgument<DecideCompanyMembershipChangeRequestCommand>(0) == command)
            result()
        }.`when`(decisions).decide(match(command))
        mockMvc
            .perform(
                post("/api/v1/company-membership-change-requests/9/decisions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"requestKey":"$KEY","expectedRequestVersion":1,"decision":"ACCEPT"}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        val cancel = CancelCompanyMembershipChangeRequestCommand(1L, 9L, 1L, KEY)
        doAnswer {
            check(it.getArgument<CancelCompanyMembershipChangeRequestCommand>(0) == cancel)
            result()
        }.`when`(cancellations).cancel(match(cancel))
        mockMvc
            .perform(
                post("/api/v1/company-membership-change-requests/9/cancellations")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"requestKey":"$KEY","expectedRequestVersion":1}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
    }

    private fun givenAuthentication() {
        doAnswer { AccountPrincipal(1L, KEY) }.`when`(authentication).authenticate(match(AccessAuthenticationCommand("placeholder")))
    }

    private inline fun <reified T> match(fallback: T): T {
        any(T::class.java)
        return fallback
    }

    private fun result() =
        CompanyMembershipChangeRequestResult(
            9L,
            2L,
            3L,
            CompanyMembershipChangeKind.REMOVE,
            CompanyMembershipChangeRequestStatus.PENDING,
            1L,
            1L,
            4L,
            "담당자",
            CompanyMembershipChangePositionSnapshot(5L, 1L, CompanyPositionType.CUSTOM, "사원"),
            setOf("COMPANY_INFORMATION_VIEW"),
            null,
            null,
            "REMOVED",
            NOW,
            null,
            null,
            null,
            null,
            CompanyMembershipChangeRequestCapabilities(true, true, false, null),
        )

    private companion object {
        val KEY: UUID = UUID.fromString("00000000-0000-0000-0000-000000000150")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-09-08T00:00:00Z")
    }
}
