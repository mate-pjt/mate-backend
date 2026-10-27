package kr.co.mate.mate_api.adapter.input.web.notification

import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationPageResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationResult
import kr.co.mate.mate_api.application.port.input.notification.AccountNotificationUseCase
import kr.co.mate.mate_api.application.port.input.notification.DeleteAccountNotificationsCommand
import kr.co.mate.mate_api.application.port.input.notification.MarkAccountNotificationReadCommand
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.notification.MyAccountNotificationUnreadCountQuery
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
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/** 인증 계정의 알림 목록·미확인 수·읽음 API를 제공하며 개인 알림 응답을 캐시하지 않는다. */
@Validated
@RestController
class AccountNotificationController(
    private val useCase: AccountNotificationUseCase,
) {
    /**
     * 인증 계정의 현재 미확인 알림 수를 반환한다.
     *
     * WebSocket 변경 신호를 받은 client가 DB 원본과 다시 동기화하는 응답이므로 캐시 저장을 금지한다.
     *
     * @param principal 미확인 알림을 소유한 인증 계정. 요청 parameter로 계정 ID를 받지 않는다.
     * @return 현재 DB에 저장된 미확인 알림 수를 담은 no-store 응답
     */
    @GetMapping("/api/v1/me/notifications/unread-count", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findUnreadCount(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<AccountNotificationUnreadCountResponse>> {
        val result = useCase.findUnreadCount(MyAccountNotificationUnreadCountQuery(principal.accountId))
        return ok(AccountNotificationUnreadCountResponse(result.unreadCount))
    }

    /**
     * 인증 계정의 알림을 최신순으로 조회한다.
     *
     * @param principal 알림을 소유한 인증 계정
     * @param page 0부터 시작하는 페이지 번호
     * @param size 페이지당 항목 수. 1 이상 100 이하여야 한다.
     * @param unreadOnly true이면 읽지 않은 알림만 content와 totalElements에 포함한다.
     * @return 요청한 알림 페이지와 필터와 무관한 현재 전체 미확인 알림 수
     */
    @GetMapping("/api/v1/me/notifications", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findPage(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
        @RequestParam(defaultValue = "false") unreadOnly: Boolean,
    ): ResponseEntity<CommonResponse<AccountNotificationPageResponse>> =
        ok(useCase.findPage(MyAccountNotificationPageQuery(principal.accountId, page, size, unreadOnly)).toResponse())

    /**
     * 인증 계정이 소유한 알림을 읽음 상태로 전환한다.
     *
     * @param principal 알림을 소유한 인증 계정
     * @param notificationId 읽을 알림 ID. 양수여야 한다.
     * @return 최초 읽음 시각이 반영된 알림. 이미 읽은 알림이면 기존 읽음 시각을 유지한다.
     */
    @PatchMapping("/api/v1/me/notifications/{notificationId}/read", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun markRead(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive notificationId: Long,
    ): ResponseEntity<CommonResponse<AccountNotificationResponse>> =
        ok(useCase.markRead(MarkAccountNotificationReadCommand(principal.accountId, notificationId)).toResponse())

    /**
     * 인증 계정의 받은 알림을 선택 또는 전체 삭제하고 개인 응답의 캐시 저장을 금지한다.
     * @param principal 삭제 대상을 소유한 인증 주체. 본문의 계정 ID는 허용하지 않는다.
     * @param body scope와 선택 ID만 허용하는 JSON 객체. 문자열 숫자·실수·enum 순번은 거절한다.
     * @return 실제 삭제 수와 현재 미확인 수의 no-store CommonResponse
     */
    @PostMapping("/api/v1/me/notification-deletions", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun delete(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestBody body: JsonNode,
    ): ResponseEntity<CommonResponse<AccountNotificationDeletionResponse>> {
        val request = AccountNotificationDeletionRequest.fromJson(body)
        val result = useCase.delete(DeleteAccountNotificationsCommand(principal.accountId, request.scope, request.notificationIds))
        return ok(AccountNotificationDeletionResponse(result.deletedCount, result.unreadCount))
    }

    private fun <T> ok(body: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(body))
}

/**
 * 인증 계정의 현재 미확인 알림 집계를 반환하는 HTTP 응답이다.
 *
 * @property unreadCount 응답 시점에 DB에서 삭제되지 않고 readAt이 null인 해당 계정 알림 행의 개수
 */
data class AccountNotificationUnreadCountResponse(
    val unreadCount: Long,
)

/** 요청 조건의 알림 page와 필터 적용 여부와 무관한 전체 미확인 알림 수를 반환한다. */
data class AccountNotificationPageResponse(
    val content: List<AccountNotificationResponse>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val unreadCount: Long,
)

/**
 * 저장된 알림과 사건 발생 당시 표시 snapshot이다.
 *
 * title·body·actionPath는 기존 알림이나 이동 대상이 없는 알림에서 null일 수 있으며 actionPath는 앱 내부 절대 경로다.
 * readAt이 null이면 아직 읽지 않은 알림이다.
 */
data class AccountNotificationResponse(
    val notificationId: Long,
    val type: AccountNotificationType,
    val resourceId: Long,
    val title: String?,
    val body: String?,
    val actionPath: String?,
    val createdAt: OffsetDateTime,
    val readAt: OffsetDateTime?,
)

private fun AccountNotificationPageResult.toResponse() =
    AccountNotificationPageResponse(content.map(AccountNotificationResult::toResponse), page, size, totalElements, totalPages, unreadCount)

private fun AccountNotificationResult.toResponse() =
    AccountNotificationResponse(notificationId, type, resourceId, titleSnapshot, bodySnapshot, actionPathSnapshot, createdAt, readAt)
