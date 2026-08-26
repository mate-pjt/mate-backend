package kr.co.mate.mate_api.adapter.input.web.notification

import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationPageResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationUseCase
import kr.co.mate.mate_api.application.port.input.notification.MarkAccountNotificationReadCommand
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationPageQuery
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

@Validated
@RestController
class AccountNotificationController(
    private val useCase: AccountNotificationUseCase,
) {
    @GetMapping("/api/v1/me/notifications", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findPage(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
        @RequestParam(defaultValue = "false") unreadOnly: Boolean,
    ): ResponseEntity<CommonResponse<AccountNotificationPageResponse>> =
        ok(useCase.findPage(MyAccountNotificationPageQuery(principal.accountId, page, size, unreadOnly)).toResponse())

    @PatchMapping("/api/v1/me/notifications/{notificationId}/read", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun markRead(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive notificationId: Long,
    ): ResponseEntity<CommonResponse<AccountNotificationResponse>> =
        ok(useCase.markRead(MarkAccountNotificationReadCommand(principal.accountId, notificationId)).toResponse())

    private fun <T> ok(body: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(body))
}

data class AccountNotificationPageResponse(
    val content: List<AccountNotificationResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val unreadCount: Long,
)

data class AccountNotificationResponse(
    val notificationId: Long,
    val type: AccountNotificationType,
    val resourceId: Long,
    val createdAt: OffsetDateTime,
    val readAt: OffsetDateTime?,
)

private fun AccountNotificationPageResult.toResponse() =
    AccountNotificationPageResponse(content.map(AccountNotificationResult::toResponse), page, size, totalElements, totalPages, unreadCount)

private fun AccountNotificationResult.toResponse() = AccountNotificationResponse(notificationId, type, resourceId, createdAt, readAt)
