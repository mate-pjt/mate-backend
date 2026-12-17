package kr.co.mate.mate_api.adapter.input.web.bid.personalfilter

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ImportCompanyPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterResult
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterSource
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterUseCase
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ResetPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.SavePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsInAnyOrder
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

@WebMvcTest(PersonalBidNoticeFilterController::class)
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
class PersonalBidNoticeFilterControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var useCase: PersonalBidNoticeFilterUseCase

    @Test
    fun `개인 필터 네 endpoint는 JWT가 없으면 use case 전에 401이다`() {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized)
        mockMvc
            .perform(
                put(PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(SAVE_REQUEST),
            ).andExpect(status().isUnauthorized)
        mockMvc
            .perform(
                post("$PATH/reset")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(VERSION_REQUEST),
            ).andExpect(status().isUnauthorized)
        mockMvc
            .perform(
                post("$PATH/import-company")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(VERSION_REQUEST),
            ).andExpect(status().isUnauthorized)

        verifyNoInteractions(useCase)
    }

    @Test
    fun `GET은 source version import 가능 여부와 빈 snapshot을 no-store로 반환한다`() {
        givenAuthentication()
        doAnswer { result(PersonalBidNoticeFilterSource.EMPTY_DEFAULT, null, false) }.`when`(useCase).get(ACCOUNT_ID)

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.source").value("EMPTY_DEFAULT"))
            .andExpect(jsonPath("$.data.version").value(nullValue()))
            .andExpect(jsonPath("$.data.canImportCompany").value(false))
            .andExpect(jsonPath("$.data.filter.regionCodes").isEmpty)
            .andExpect(jsonPath("$.data.filter.jointContract").value("ALL"))
    }

    @Test
    fun `PUT은 client companyId 없이 전체 snapshot을 account command로 전달한다`() {
        givenAuthentication()
        var received: SavePersonalBidNoticeFilterCommand? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            result(PersonalBidNoticeFilterSource.SAVED, 3L, true, received!!.filter)
        }.`when`(useCase).save(anySaveCommand())

        mockMvc
            .perform(
                put(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(SAVE_REQUEST),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.source").value("SAVED"))
            .andExpect(jsonPath("$.data.version").value(3))
            .andExpect(jsonPath("$.data.filter.bidTypes[0]").value("GOODS"))
            .andExpect(jsonPath("$.data.filter.industryCodes[0]").value("1234"))
            .andExpect(jsonPath("$.data.filter.contractMethods").value(containsInAnyOrder("GENERAL", "NEGOTIATED")))

        assertThat(received?.accountId).isEqualTo(ACCOUNT_ID)
        assertThat(received?.expectedVersion).isEqualTo(2L)
    }

    @Test
    fun `reset과 import는 expectedVersion만 본인 account command로 전달한다`() {
        givenAuthentication()
        var reset: ResetPersonalBidNoticeFilterCommand? = null
        var imported: ImportCompanyPersonalBidNoticeFilterCommand? = null
        doAnswer { invocation ->
            reset = invocation.getArgument(0)
            result(PersonalBidNoticeFilterSource.SAVED, 3L, true)
        }.`when`(useCase).reset(anyResetCommand())
        doAnswer { invocation ->
            imported = invocation.getArgument(0)
            result(PersonalBidNoticeFilterSource.SAVED, 4L, true)
        }.`when`(useCase).importCompany(anyImportCommand())

        mockMvc
            .perform(
                post("$PATH/reset")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(VERSION_REQUEST),
            ).andExpect(status().isOk)
        mockMvc
            .perform(
                post("$PATH/import-company")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(VERSION_REQUEST),
            ).andExpect(status().isOk)

        assertThat(reset).isEqualTo(ResetPersonalBidNoticeFilterCommand(ACCOUNT_ID, 2L))
        assertThat(imported).isEqualTo(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, 2L))
    }

    @Test
    fun `import는 확인한 회사 ID를 command로 전달하고 없으면 null로 전달한다`() {
        givenAuthentication()
        val imported = mutableListOf<ImportCompanyPersonalBidNoticeFilterCommand>()
        doAnswer { invocation ->
            imported += invocation.getArgument<ImportCompanyPersonalBidNoticeFilterCommand>(0)
            result(PersonalBidNoticeFilterSource.SAVED, 4L, true)
        }.`when`(useCase).importCompany(anyImportCommand())

        listOf("""{"expectedVersion":2,"confirmedCompanyId":77}""", VERSION_REQUEST).forEach { body ->
            mockMvc
                .perform(
                    post("$PATH/import-company")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                ).andExpect(status().isOk)
        }

        assertThat(imported).containsExactly(
            ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, 2L, 77L),
            ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, 2L, null),
        )
    }

    @Test
    fun `PUT은 unknown enum과 모순된 날짜 금액 지역 조건을 400으로 거절한다`() {
        givenAuthentication()
        val invalidFilters =
            listOf(
                """{"bidTypes":["UNKNOWN"]}""",
                """{"dateFrom":"2026-08-01"}""",
                """{"dateType":"BID_CLOSE","dateFrom":"2026-08-02","dateTo":"2026-08-01"}""",
                """{"amountMin":100}""",
                """{"amountType":"BASE_PRICE","amountMin":200,"amountMax":100}""",
                """{"regionOnly":true}""",
                """{"jointContract":"unknown"}""",
            )

        invalidFilters.forEach { filter ->
            mockMvc
                .perform(
                    put(PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""{"expectedVersion":null,"filter":$filter}"""),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))
        }

        verifyNoInteractions(useCase)
    }

    @Test
    fun `회사 없음과 stale version 오류를 공개 code로 반환한다`() {
        givenAuthentication()
        doAnswer { throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND) }
            .`when`(useCase)
            .importCompany(anyImportCommand())
        doAnswer { throw MateException(GlobalErrorCode.RESOURCE_CONFLICT) }
            .`when`(useCase)
            .reset(anyResetCommand())

        mockMvc
            .perform(
                post("$PATH/import-company")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(VERSION_REQUEST),
            ).andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value(CompanyErrorCode.COMPANY_NOT_FOUND.code))
        mockMvc
            .perform(
                post("$PATH/reset")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(VERSION_REQUEST),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value(GlobalErrorCode.RESOURCE_CONFLICT.code))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun result(
        source: PersonalBidNoticeFilterSource,
        version: Long?,
        canImport: Boolean,
        filter: PersonalBidNoticeFilter = PersonalBidNoticeFilter.empty(),
    ) = PersonalBidNoticeFilterResult(source, version, canImport, filter)

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anySaveCommand(): SavePersonalBidNoticeFilterCommand {
        any<SavePersonalBidNoticeFilterCommand>()
        return SavePersonalBidNoticeFilterCommand(1L, null, PersonalBidNoticeFilter.empty())
    }

    private fun anyResetCommand(): ResetPersonalBidNoticeFilterCommand {
        any<ResetPersonalBidNoticeFilterCommand>()
        return ResetPersonalBidNoticeFilterCommand(1L, null)
    }

    private fun anyImportCommand(): ImportCompanyPersonalBidNoticeFilterCommand {
        any<ImportCompanyPersonalBidNoticeFilterCommand>()
        return ImportCompanyPersonalBidNoticeFilterCommand(1L, null)
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val TOKEN = "header.payload.signature"
        const val PATH = "/api/v1/bid-notice-filters/current"
        const val VERSION_REQUEST = """{"expectedVersion":2}"""
        const val SAVE_REQUEST =
            """{"expectedVersion":2,"filter":{"bidTypes":["GOODS"],"regionCodes":["11"],"industryCodes":["1234"],"contractMethods":["GENERAL","NEGOTIATED"],"dateType":"BID_CLOSE","dateFrom":"2026-08-01","dateTo":"2026-08-31","amountType":"ESTIMATED_PRICE","amountMin":100,"amountMax":200,"regionOnly":true,"jointContract":"AVAILABLE"}}"""
        val PRINCIPAL = AccountPrincipal(ACCOUNT_ID, UUID.fromString("10000000-0000-0000-0000-000000000151"))
    }
}
