package kr.co.mate.mate_api.application.port.input.notification

import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import java.time.OffsetDateTime

/** 인증 계정이 자신의 알림을 조회하고 읽음 상태를 변경하는 입력 경계다. */
interface AccountNotificationUseCase {
    /**
     * 인증 계정의 알림을 최신순으로 조회한다.
     *
     * @param query 인증 계정, 0 기반 페이지 정보와 미확인 알림 한정 여부
     * @return 알림 페이지와 현재 계정의 전체 미확인 알림 수
     */
    fun findPage(query: MyAccountNotificationPageQuery): AccountNotificationPageResult

    /**
     * 인증 계정이 소유한 알림을 읽음 상태로 전환한다.
     *
     * @param command 인증 계정과 읽을 알림 ID
     * @return 최초 읽음 시각이 반영된 알림. 이미 읽은 알림은 기존 읽음 시각을 유지한다.
     */
    fun markRead(command: MarkAccountNotificationReadCommand): AccountNotificationResult
}

data class MyAccountNotificationPageQuery(
    val accountId: Long,
    val page: Int,
    val size: Int,
    val unreadOnly: Boolean,
)

data class MarkAccountNotificationReadCommand(
    val accountId: Long,
    val notificationId: Long,
)

data class AccountNotificationPageResult(
    val content: List<AccountNotificationResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val unreadCount: Long,
) {
    val totalPages: Int = if (totalElements == 0L) 0 else ((totalElements + size - 1) / size).toInt()
}

/**
 * 사용자에게 노출할 알림 사건과 생성 당시 표시 snapshot이다.
 *
 * title·body·actionPath snapshot은 기존 알림이나 이동 대상이 없는 알림에서 null일 수 있다.
 * readAt이 null이면 아직 읽지 않은 알림이다.
 */
data class AccountNotificationResult(
    val notificationId: Long,
    val type: AccountNotificationType,
    val resourceId: Long,
    val titleSnapshot: String?,
    val bodySnapshot: String?,
    val actionPathSnapshot: String?,
    val createdAt: OffsetDateTime,
    val readAt: OffsetDateTime?,
)
