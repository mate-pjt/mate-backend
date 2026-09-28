package kr.co.mate.mate_api.adapter.input.web.companymembership

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.DeleteCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.DeleteCompanyPositionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.DeletedCompanyPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.GetCompanyPositionsQuery
import kr.co.mate.mate_api.application.port.input.companymembership.GetCompanyPositionsUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.RenameCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.RenameCompanyPositionUseCase
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.CompanyPositionErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyPositionController::class)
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
class CompanyPositionControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var getUseCase: GetCompanyPositionsUseCase

    @MockitoBean
    private lateinit var createUseCase: CreateCompanyPositionUseCase

    @MockitoBean
    private lateinit var renameUseCase: RenameCompanyPositionUseCase

    @MockitoBean
    private lateinit var deleteUseCase: DeleteCompanyPositionUseCase

    @Test
    fun `모든 position endpoint는 JWT 없이는 use case 전에 401이다`() {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized)
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY)).andExpect(status().isUnauthorized)
        mockMvc.perform(patch(ITEM_PATH).contentType(MediaType.APPLICATION_JSON).content(RENAME_BODY)).andExpect(status().isUnauthorized)
        mockMvc.perform(delete(ITEM_PATH).queryParam("expectedVersion", "1")).andExpect(status().isUnauthorized)
        verifyNoInteractions(getUseCase, createUseCase, renameUseCase, deleteUseCase)
    }

    @Test
    fun `GET은 system을 type에서 계산한 bounded active 목록을 반환한다`() {
        givenAuthentication()
        var received: GetCompanyPositionsQuery? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            listOf(position(CompanyPositionType.REPRESENTATIVE, "대표자"), position(CompanyPositionType.CUSTOM, "사원"))
        }.`when`(getUseCase).get(anyGetQuery())

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data[0].type").value("REPRESENTATIVE"))
            .andExpect(jsonPath("$.data[0].system").value(true))
            .andExpect(jsonPath("$.data[1].system").value(false))
            .andExpect(jsonPath("$.data[0].companyId").doesNotExist())

        assertThat(received).isEqualTo(GetCompanyPositionsQuery(ACCOUNT_ID, COMPANY_ID))
    }

    @Test
    fun `POST PATCH DELETE는 승인된 request와 status response shape를 전달한다`() {
        givenAuthentication()
        doAnswer { position(CompanyPositionType.CUSTOM, "사원") }.`when`(createUseCase).create(anyCreateCommand())
        doAnswer { position(CompanyPositionType.CUSTOM, "매니저", 2L) }.`when`(renameUseCase).rename(anyRenameCommand())
        doAnswer { DeletedCompanyPositionResult(POSITION_ID, 3L, NOW) }.`when`(deleteUseCase).delete(anyDeleteCommand())

        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(CREATE_BODY),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.name").value("사원"))
        mockMvc
            .perform(
                patch(ITEM_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(RENAME_BODY),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.version").value(2))
        mockMvc
            .perform(
                delete(ITEM_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .queryParam("expectedVersion", "2"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.positionId").value(POSITION_ID))
            .andExpect(jsonPath("$.data.version").value(3))
    }

    @Test
    fun `invalid positive binding과 missing field는 use case 전에 400이다`() {
        givenAuthentication()
        mockMvc
            .perform(
                patch(ITEM_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"name":"사원","expectedVersion":0}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))
        mockMvc
            .perform(
                delete(ITEM_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .queryParam("expectedVersion", "0"),
            ).andExpect(status().isBadRequest)
        verifyNoInteractions(renameUseCase, deleteUseCase)
    }

    @Test
    fun `stable position error code를 그대로 공개한다`() {
        givenAuthentication()
        doAnswer { throw MateException(CompanyPositionErrorCode.SYSTEM_POSITION_IMMUTABLE) }
            .`when`(renameUseCase)
            .rename(anyRenameCommand())

        mockMvc
            .perform(
                patch(ITEM_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(RENAME_BODY),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CP003"))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun position(
        type: CompanyPositionType,
        name: String,
        version: Long = 1L,
    ) = CompanyPositionResult(POSITION_ID, name, type, version, NOW, NOW)

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyGetQuery(): GetCompanyPositionsQuery {
        any<GetCompanyPositionsQuery>()
        return GetCompanyPositionsQuery(1L, 1L)
    }

    private fun anyCreateCommand(): CreateCompanyPositionCommand {
        any<CreateCompanyPositionCommand>()
        return CreateCompanyPositionCommand(1L, 1L, "placeholder")
    }

    private fun anyRenameCommand(): RenameCompanyPositionCommand {
        any<RenameCompanyPositionCommand>()
        return RenameCompanyPositionCommand(1L, 1L, 1L, "placeholder", 1L)
    }

    private fun anyDeleteCommand(): DeleteCompanyPositionCommand {
        any<DeleteCompanyPositionCommand>()
        return DeleteCompanyPositionCommand(1L, 1L, 1L, 1L)
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val COMPANY_ID = 77L
        const val POSITION_ID = 8L
        const val TOKEN = "header.payload.signature"
        const val PATH = "/api/v1/companies/$COMPANY_ID/positions"
        const val ITEM_PATH = "$PATH/$POSITION_ID"
        const val CREATE_BODY = """{"name":"사원"}"""
        const val RENAME_BODY = """{"name":"매니저","expectedVersion":1}"""
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-25T12:00:00Z")
        val PRINCIPAL = AccountPrincipal(ACCOUNT_ID, UUID.fromString("20000000-0000-0000-0000-000000000144"))
    }
}
