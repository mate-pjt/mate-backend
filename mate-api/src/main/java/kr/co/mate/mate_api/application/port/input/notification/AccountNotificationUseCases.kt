package kr.co.mate.mate_api.application.port.input.notification

import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import java.time.OffsetDateTime

/** 인증 계정이 자신의 알림 목록·미확인 수를 조회하고 읽음 상태를 변경하는 입력 경계다. */
interface AccountNotificationUseCase {
    /**
     * 인증 계정의 현재 미확인 알림 수를 DB 원본 기준으로 조회한다. 아직 야간 보류 중인 알림은 세지 않는다.
     *
     * 실시간 변경 신호는 재조회 계기일 뿐 개수를 운반하지 않으므로, 호출할 때마다 저장된 현재 상태를 반환한다.
     *
     * @param query 미확인 알림을 소유한 인증 계정
     * @return 해당 계정에서 삭제되지 않고 아직 읽지 않은 알림의 정확한 현재 개수
     * @throws kr.co.mate.mate_api.global.exception.MateException 계정이 없거나 활성 상태가 아닐 때
     */
    fun findUnreadCount(query: MyAccountNotificationUnreadCountQuery): AccountNotificationUnreadCountResult

    /**
     * 인증 계정의 삭제되지 않은 알림을 최신순으로 조회한다. 아직 야간 보류 중인 알림은 보이지 않는다.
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
     * @throws kr.co.mate.mate_api.global.exception.MateException 없는·타인·삭제 알림은 NOTIFICATION_NOT_FOUND다.
     */
    fun markRead(command: MarkAccountNotificationReadCommand): AccountNotificationResult

    /**
     * 인증 계정의 선택 알림 또는 삭제 실행 시 보이는 전체 알림을 숨긴다.
     *
     * 삭제 행의 사건 식별자는 보존하여 재처리로 복원되지 않게 한다. 타인·없는·기삭제 ID는
     * 존재 여부를 구분하지 않고 건너뛴다. 기삭제 행은 최초 삭제 시각을 유지한다.
     * ALL은 매 호출의 SQL snapshot에 보이는 미삭제 행을 대상으로 하므로 나중에 도착한 새 알림도 후속 호출에서는 대상이 된다.
     * @param command 인증 계정, 삭제 범위와 선택 ID. SELECTED는 양수 ID 1~1000개, ALL은 빈 ID 목록이다.
     * @return 실제 변경 수와 삭제 후 조회한 미확인 수. ALL 실행 이후 신규 알림은 남을 수 있다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 계정이 없거나 비활성, 범위와 ID 조합이 잘못된 경우
     */
    fun delete(command: DeleteAccountNotificationsCommand): AccountNotificationDeletionResult
}

/** 야간 수신 미동의 계정에 숨겨 둔 야간 알림을 공개 시각이 지나면 보이게 하는 입력 경계다. */
interface ReleaseHeldAccountNotificationsUseCase {
    /**
     * 공개 시각(다음 09:00 KST)이 지난 보류 알림을 공개하고 해당 계정에 실시간 변경 신호를 보낸다.
     *
     * 여러 번 호출해도 이미 공개한 알림은 다시 처리하지 않으므로 계정마다 신호는 한 번만 나간다.
     *
     * @return 이번 호출에서 공개한 알림 수. 공개할 알림이 없으면 0이다.
     */
    fun releaseDue(): Int
}

/**
 * 인증 계정의 미확인 알림 수를 조회하는 application 입력이다.
 *
 * @property accountId HTTP 요청값이 아니라 인증 주체에서 확정한 알림 소유 계정 ID
 */
data class MyAccountNotificationUnreadCountQuery(
    val accountId: Long,
)

/**
 * DB에 현재 저장된 인증 계정의 미확인 알림 집계 결과다.
 *
 * @property unreadCount 삭제되지 않고 readAt이 아직 기록되지 않은 계정 알림 행의 개수
 */
data class AccountNotificationUnreadCountResult(
    val unreadCount: Long,
)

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

/** 받은 알림 삭제 범위. SELECTED는 명시한 ID, ALL은 계정의 전체 미삭제 알림이다. */
enum class AccountNotificationDeletionScope { SELECTED, ALL }

/** 인증 계정의 삭제 요청. ID 중복은 정규화하며 상한은 정규화 전 원래 목록에 적용한다. */
data class DeleteAccountNotificationsCommand(
    val accountId: Long,
    val scope: AccountNotificationDeletionScope,
    val notificationIds: List<Long> = emptyList(),
)

/** 실제 변경된 알림 수와 변경 후 조회 시점의 계정 미확인 수다. */
data class AccountNotificationDeletionResult(
    val deletedCount: Long,
    val unreadCount: Long,
)
