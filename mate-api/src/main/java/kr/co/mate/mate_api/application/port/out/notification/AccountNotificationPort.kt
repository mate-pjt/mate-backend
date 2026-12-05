package kr.co.mate.mate_api.application.port.out.notification

import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import java.time.OffsetDateTime

/** 계정 알림의 사건 단위 저장, 목록·미확인 수·단건 조회와 읽음 전이를 제공한다. */
interface AccountNotificationPort {
    /**
     * 한 계정에 현재 저장된 미확인 알림 행의 개수를 조회한다.
     *
     * @param accountId 미확인 알림을 소유한 계정 ID
     * @param now 공개 시각(available_at)과 비교할 서버 시각. 아직 보류 중인 야간 알림은 세지 않는다.
     * @return 삭제되지 않고 공개됐으며 readAt이 null인 알림 행의 정확한 현재 개수
     */
    fun countUnread(
        accountId: Long,
        now: OffsetDateTime,
    ): Long

    /**
     * 지정한 계정들에 동일한 알림 사건을 저장한다.
     *
     * @param command 수신 계정, 원인 자원, 사건 중복 제거 key, 표시 snapshot과 생성 시각
     *
     * 계정과 deduplication key가 같은 행은 다시 생성하지 않는다.
     * 야간 수신 미동의 계정에게 야간에 생긴 알림은 다음 09:00 KST까지 목록·미확인 수에서 숨긴다.
     */
    fun insert(command: AccountNotificationInsertCommand)

    /**
     * 한 계정의 삭제되지 않고 공개된 알림을 최신순으로 조회한다.
     *
     * @param query 계정, 0 기반 페이지 정보, 미확인 알림 한정 여부와 공개 여부를 판단할 서버 시각
     * @return 요청 조건의 페이지, 조건에 맞는 전체 수와 필터와 무관한 미확인 수
     */
    fun findPage(query: AccountNotificationPageReadQuery): AccountNotificationPageReadModel

    /**
     * 알림 ID로 저장된 사건을 조회한다.
     *
     * @param notificationId 조회할 알림 ID
     * @param now 공개 여부를 판단할 서버 시각
     * @return 삭제되지 않고 공개된 알림. 존재하지 않거나 삭제됐거나 아직 야간 보류 중이면 null이다.
     *
     * 이 경계는 계정 소유권을 판정하지 않으므로 호출자가 반환 행의 accountId를 확인해야 한다.
     */
    fun findById(
        notificationId: Long,
        now: OffsetDateTime,
    ): AccountNotificationRecord?

    /**
     * 아직 읽지 않은 소유 계정의 알림에 최초 읽음 시각을 기록한다.
     *
     * @param command 알림·계정 ID와 서버에서 확정한 읽음 시각. 읽음 시각보다 늦게 공개되는 보류 알림은 바꾸지 않는다.
     * @return 이번 호출이 읽음 상태를 변경했으면 true, 대상이 없거나 삭제됐거나 보류 중이거나 이미 읽었으면 false
     */
    fun markRead(command: AccountNotificationMarkReadCommand): Boolean

    /**
     * 명시한 ID 중 본인 소유의 미삭제·공개 알림에 최초 삭제 시각을 기록한다.
     *
     * @param command 소유 계정, 선택한 ID 집합과 서버의 삭제 시각. 빈 집합은 변경하지 않는다.
     * @return 실제 변경된 행 수. 타인·없는·기삭제·보류 중 ID는 포함하지 않으며 재요청은 0일 수 있다.
     */
    fun deleteSelected(command: AccountNotificationDeleteSelectedCommand): Long

    /**
     * 삭제 SQL 실행 시 보이는 본인 미삭제 알림 전부에 삭제 시각을 기록한다.
     *
     * @param command 소유 계정과 서버의 삭제 시각
     * @return 실제 변경된 행 수. 그 SQL snapshot 이후 새로 저장된 알림과 삭제 시각에 아직 보류 중인 알림은 포함하지 않는다.
     */
    fun deleteAll(command: AccountNotificationDeleteAllCommand): Long

    /**
     * 공개 시각이 지난 야간 보류 알림의 보류를 풀어 해당 계정들에 실시간 변경 신호를 보낸다.
     *
     * @param now 보류 해제 기준 서버 시각. 공개 시각이 이 시각 이하인 보류 알림만 대상이다.
     * @return 보류를 푼 알림 수. 이미 풀린 알림은 다시 세지 않으므로 같은 시각으로 다시 호출하면 0이다.
     */
    fun releaseDueHeld(now: OffsetDateTime): Int

    /**
     * 한 계정의 모든 야간 보류 알림을 즉시 공개하고 그 계정에 실시간 변경 신호를 보낸다.
     *
     * @param accountId 야간 수신에 동의한 계정 ID
     * @return 보류를 푼 알림 수. 보류 중인 알림이 없으면 0이다.
     */
    fun releaseHeld(accountId: Long): Int
}

/**
 * 여러 계정에 저장할 하나의 알림 사건이다.
 *
 * @property accountIds 알림을 받을 계정 ID 집합
 * @property type 알림 사건의 종류
 * @property resourceId 알림 원인이 된 자원 ID
 * @property createdAt 사건이 발생한 서버 시각
 * @property deduplicationKey 같은 계정에서 동일 사건인지 판정하는 key. 생략하면 기존 type+resource 멱등성을 유지하며,
 * 서로 다른 key를 지정하면 type과 resource가 같아도 별도 사건으로 저장한다.
 * @property titleSnapshot 사건 발생 당시 확정한 제목. 작성자가 제공하지 않으면 null이다.
 * @property bodySnapshot 사건 발생 당시 확정한 본문. 작성자가 제공하지 않으면 null이다.
 * @property actionPathSnapshot 사건 발생 당시 확정한 앱 내부 절대 경로. 이동 대상이 없으면 null이다.
 */
data class AccountNotificationInsertCommand(
    val accountIds: Set<Long>,
    val type: AccountNotificationType,
    val resourceId: Long,
    val createdAt: OffsetDateTime,
    val deduplicationKey: String = "${type.name}:$resourceId",
    val titleSnapshot: String? = null,
    val bodySnapshot: String? = null,
    val actionPathSnapshot: String? = null,
)

/** 목록 조회 조건이다. now보다 늦게 공개되는 야간 보류 알림은 결과와 개수에서 뺀다. */
data class AccountNotificationPageReadQuery(
    val accountId: Long,
    val page: Int,
    val size: Int,
    val unreadOnly: Boolean,
    val now: OffsetDateTime,
)

data class AccountNotificationPageReadModel(
    val content: List<AccountNotificationRecord>,
    val totalElements: Long,
    val unreadCount: Long,
)

/**
 * 저장된 알림 사건과 표시 snapshot이다.
 *
 * snapshot은 원본 자원이 나중에 바뀌어도 알림 생성 당시 내용을 유지하며, 기존 작성자가 값을 남기지 않았으면 null일 수 있다.
 * readAt이 null이면 아직 읽지 않은 알림이다.
 */
data class AccountNotificationRecord(
    val id: Long,
    val accountId: Long,
    val type: AccountNotificationType,
    val resourceId: Long,
    val deduplicationKey: String,
    val titleSnapshot: String?,
    val bodySnapshot: String?,
    val actionPathSnapshot: String?,
    val createdAt: OffsetDateTime,
    val readAt: OffsetDateTime?,
)

data class AccountNotificationMarkReadCommand(
    val notificationId: Long,
    val accountId: Long,
    val readAt: OffsetDateTime,
)

/** 선택 삭제 저장 요청. 삭제 행은 사건 중복 제거와 발송 수신 이력을 위해 보존한다. */
data class AccountNotificationDeleteSelectedCommand(
    val accountId: Long,
    val notificationIds: Set<Long>,
    val deletedAt: OffsetDateTime,
)

/** 계정 전체의 미삭제 알림에 적용할 삭제 시각이다. */
data class AccountNotificationDeleteAllCommand(
    val accountId: Long,
    val deletedAt: OffsetDateTime,
)
