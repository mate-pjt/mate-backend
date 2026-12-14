package kr.co.mate.mate_api.adapter.input.web.notification

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationDeletionResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationDeletionScope
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationPageResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationUnreadCountResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationUseCase
import kr.co.mate.mate_api.application.port.input.notification.DeleteAccountNotificationsCommand
import kr.co.mate.mate_api.application.port.input.notification.MarkAccountNotificationReadCommand
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationUnreadCountQuery
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verify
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(AccountNotificationController::class)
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
class AccountNotificationControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var useCase: AccountNotificationUseCase

    @Test
    fun `unread count uses only authenticated account and returns no-store CommonResponse`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer { AccountNotificationUnreadCountResult(6L) }
            .`when`(useCase)
            .findUnreadCount(anyUnreadCountQuery())

        mockMvc
            .perform(
                get("/api/v1/me/notifications/unread-count")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .queryParam("accountId", "999"),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.unreadCount").value(6))

        verify(useCase).findUnreadCount(MyAccountNotificationUnreadCountQuery(PRINCIPAL.accountId))
    }

    @Test
    fun `unauthenticated unread count request remains unauthorized`() {
        mockMvc
            .perform(get("/api/v1/me/notifications/unread-count"))
            .andExpect(status().isUnauthorized)
    }

    @Test
    fun `notification endpoints expose unread count and persisted read time`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer { AccountNotificationPageResult(listOf(notification()), 0, 20, 1L, 4L) }
            .`when`(useCase)
            .findPage(anyPageQuery())
        doAnswer { notification(NOW) }.`when`(useCase).markRead(anyReadCommand())

        mockMvc
            .perform(
                get("/api/v1/me/notifications")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .queryParam("unreadOnly", "true"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.unreadCount").value(4))
            .andExpect(jsonPath("$.data.content[0].type").value("COMPANY_MEMBERSHIP_REQUEST_APPROVED"))
            .andExpect(jsonPath("$.data.content[0].title").value(nullValue()))
            .andExpect(jsonPath("$.data.content[0].body").value(nullValue()))
            .andExpect(jsonPath("$.data.content[0].actionPath").value(nullValue()))
        mockMvc
            .perform(patch("/api/v1/me/notifications/10/read").header(HttpHeaders.AUTHORIZATION, "Bearer token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.readAt").value("2026-08-26T00:00:00Z"))
    }

    @Test
    fun `notification list exposes persisted delivery snapshots without changing legacy fields`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer {
            AccountNotificationPageResult(
                listOf(notification(title = "소속 승인", body = "소속 신청이 승인되었습니다.", actionPath = "/companies/20")),
                0,
                20,
                1L,
                1L,
            )
        }.`when`(useCase).findPage(anyPageQuery())

        mockMvc
            .perform(get("/api/v1/me/notifications").header(HttpHeaders.AUTHORIZATION, "Bearer token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.content[0].resourceId").value(20))
            .andExpect(jsonPath("$.data.content[0].title").value("소속 승인"))
            .andExpect(jsonPath("$.data.content[0].body").value("소속 신청이 승인되었습니다."))
            .andExpect(jsonPath("$.data.content[0].actionPath").value("/companies/20"))
    }

    @Test
    fun `notification list serializes every bid notice type with its stored display values`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        val types =
            listOf(
                AccountNotificationType.BID_NOTICE_CORRECTED,
                AccountNotificationType.BID_NOTICE_REANNOUNCED,
                AccountNotificationType.BID_NOTICE_RESULT_COMPLETED,
                AccountNotificationType.BID_NOTICE_CANCELLED,
            )
        doAnswer {
            AccountNotificationPageResult(
                types.mapIndexed { index, type ->
                    notification(
                        type = type,
                        resourceId = 700L + index,
                        title = "${type.name} 제목",
                        body = "${type.name} 본문",
                        actionPath = "/bid-notices/${700L + index}",
                    )
                },
                0,
                20,
                types.size.toLong(),
                types.size.toLong(),
            )
        }.`when`(useCase).findPage(anyPageQuery())
        doAnswer {
            notification(
                readAt = NOW,
                type = AccountNotificationType.BID_NOTICE_RESULT_COMPLETED,
                resourceId = 702L,
                title = "개찰 결과가 공개되었습니다",
                body = "도로 보수 공사",
                actionPath = "/bid-notices/702",
            )
        }.`when`(useCase).markRead(anyReadCommand())

        val result = mockMvc.perform(get("/api/v1/me/notifications").header(HttpHeaders.AUTHORIZATION, "Bearer token"))

        types.forEachIndexed { index, type ->
            result
                .andExpect(jsonPath("$.data.content[$index].type").value(type.name))
                .andExpect(jsonPath("$.data.content[$index].resourceId").value(700 + index))
                .andExpect(jsonPath("$.data.content[$index].title").value("${type.name} 제목"))
                .andExpect(jsonPath("$.data.content[$index].body").value("${type.name} 본문"))
                .andExpect(jsonPath("$.data.content[$index].actionPath").value("/bid-notices/${700 + index}"))
        }
        mockMvc
            .perform(patch("/api/v1/me/notifications/10/read").header(HttpHeaders.AUTHORIZATION, "Bearer token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.type").value("BID_NOTICE_RESULT_COMPLETED"))
            .andExpect(jsonPath("$.data.resourceId").value(702))
            .andExpect(jsonPath("$.data.title").value("개찰 결과가 공개되었습니다"))
            .andExpect(jsonPath("$.data.body").value("도로 보수 공사"))
            .andExpect(jsonPath("$.data.actionPath").value("/bid-notices/702"))
            .andExpect(jsonPath("$.data.readAt").value("2026-08-26T00:00:00Z"))
    }

    private fun anyDeleteCommand(): DeleteAccountNotificationsCommand =
        any(DeleteAccountNotificationsCommand::class.java)
            ?: DeleteAccountNotificationsCommand(PRINCIPAL.accountId, AccountNotificationDeletionScope.ALL)

    @Test
    fun `deletion uses authenticated actor and returns actual counts without cache`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer { AccountNotificationDeletionResult(42L, 3L) }.`when`(useCase).delete(anyDeleteCommand())
        mockMvc
            .perform(
                post("/api/v1/me/notification-deletions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .queryParam("accountId", "999")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"scope":"ALL"}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.deletedCount").value(42))
            .andExpect(jsonPath("$.data.unreadCount").value(3))
        verify(useCase).delete(DeleteAccountNotificationsCommand(PRINCIPAL.accountId, AccountNotificationDeletionScope.ALL))
    }

    @Test
    fun `selected deletion binds explicit integer ids`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer { AccountNotificationDeletionResult(2L, 0L) }.`when`(useCase).delete(anyDeleteCommand())
        mockMvc
            .perform(
                post("/api/v1/me/notification-deletions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"scope":"SELECTED","notificationIds":[11,11,12]}"""),
            ).andExpect(status().isOk)
        verify(
            useCase,
        ).delete(DeleteAccountNotificationsCommand(PRINCIPAL.accountId, AccountNotificationDeletionScope.SELECTED, listOf(11L, 11L, 12L)))
    }

    @Test
    fun `unauthenticated deletion is unauthorized`() {
        mockMvc
            .perform(post("/api/v1/me/notification-deletions").contentType(MediaType.APPLICATION_JSON).content("""{"scope":"ALL"}"""))
            .andExpect(status().isUnauthorized)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "{}", "null", "[]", "{\"scope\":null}", "{\"scope\":0}", "{\"scope\":\"UNKNOWN\"}",
            "{\"scope\":\"ALL\",\"notificationIds\":[1]}", "{\"scope\":\"ALL\",\"accountId\":999}",
            "{\"scope\":\"SELECTED\"}", "{\"scope\":\"SELECTED\",\"notificationIds\":[]}",
            "{\"scope\":\"SELECTED\",\"notificationIds\":[0]}", "{\"scope\":\"SELECTED\",\"notificationIds\":[-1]}",
            "{\"scope\":\"SELECTED\",\"notificationIds\":[1.9]}", "{\"scope\":\"SELECTED\",\"notificationIds\":[\"1\"]}",
            "{\"scope\":\"SELECTED\",\"notificationIds\":[true]}", "{\"scope\":\"SELECTED\",\"notificationIds\":[null]}",
            "{\"scope\":\"SELECTED\",\"notificationIds\":[9223372036854775808]}",
        ],
    )
    fun `invalid deletion JSON is rejected without coercion`(body: String) {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        mockMvc
            .perform(
                post("/api/v1/me/notification-deletions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body),
            ).andExpect(status().isBadRequest)
    }

    private fun notification(
        readAt: OffsetDateTime? = null,
        type: AccountNotificationType = AccountNotificationType.COMPANY_MEMBERSHIP_REQUEST_APPROVED,
        resourceId: Long = 20L,
        title: String? = null,
        body: String? = null,
        actionPath: String? = null,
    ) = AccountNotificationResult(
        10L,
        type,
        resourceId,
        title,
        body,
        actionPath,
        NOW.minusMinutes(1),
        readAt,
    )

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyPageQuery(): MyAccountNotificationPageQuery {
        any<MyAccountNotificationPageQuery>()
        return MyAccountNotificationPageQuery(1L, 0, 20, false)
    }

    private fun anyUnreadCountQuery(): MyAccountNotificationUnreadCountQuery {
        any<MyAccountNotificationUnreadCountQuery>()
        return MyAccountNotificationUnreadCountQuery(1L)
    }

    private fun anyReadCommand(): MarkAccountNotificationReadCommand {
        any<MarkAccountNotificationReadCommand>()
        return MarkAccountNotificationReadCommand(1L, 10L)
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val PRINCIPAL = AccountPrincipal(1L, UUID.fromString("00000000-0000-0000-0000-000000000150"))
    }
}
