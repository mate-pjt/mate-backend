package kr.co.mate.mate_api.application.port.out.bidnoticealert

import java.time.OffsetDateTime

/** 계정별 공고 알림 등록·해제 이력을 공고의 현재 공개 여부와 별도로 보관하고 현재 등록 상태를 읽는다. */
interface AccountBidNoticeAlertLifecyclePort {
    /**
     * 계정·공고당 한 행으로 활성 상태를 수렴시키며 중복 활성화는 기존 시작 시각을 보존한다.
     *
     * @param command 계정·공고 ID와 서버에서 확정한 등록 시작 시각
     * @return 확정된 등록 상태. 공고가 없거나 삭제됐으면 저장하지 않고 null을 반환한다.
     */
    fun activate(command: SaveAccountBidNoticeAlertCommand): AccountBidNoticeAlertRecord?

    /**
     * 활성 행에만 최초 해제 시각을 기록하고 마지막 등록 시작 시각이 포함된 현재 상태를 반환한다.
     *
     * @param command 계정·공고 ID와 서버에서 확정한 해제 시각
     * @return 해제 후 상태. 소유 계정의 등록 행이 없으면 null이다.
     *
     * 중복 해제는 최초 해제 시각을 바꾸지 않는다.
     */
    fun deactivate(command: DisableAccountBidNoticeAlertCommand): AccountBidNoticeAlertRecord?

    /**
     * 계정의 켜진 알림 중 지정한 공고들(또는 전부)에 같은 해제 시각을 한 번에 기록한다.
     *
     * @param command 계정, 해제할 공고 ID 집합(null이면 계정의 켜진 알림 전부)과 서버에서 확정한 해제 시각
     * @return 이번에 켜진 상태에서 꺼진 행 수. 이미 꺼졌거나 등록 행이 없는 공고는 세지 않는다.
     *
     * 이미 꺼진 행은 건드리지 않아 최초 해제 시각을 바꾸지 않으며, 공고의 공개·삭제 여부와 관계없이 끈다.
     */
    fun deactivateAll(command: DisableAccountBidNoticeAlertsCommand): Int

    /**
     * 계정 소유 범위에서 한 공고의 등록 상태를 조회한다.
     *
     * @param query 계정과 공고를 함께 지정한 조회 조건
     * @return 소유 행이 없으면 null, 해제됐거나 공고가 삭제됐으면 비활성 상태
     */
    fun find(query: AccountBidNoticeAlertReadQuery): AccountBidNoticeAlertRecord?
}

/** 인증 계정 소유권과 서버에서 확정한 새 등록 시작 시각을 저장 경계로 전달한다. */
data class SaveAccountBidNoticeAlertCommand(
    val accountId: Long,
    val bidNoticeId: Long,
    val registeredAt: OffsetDateTime,
)

/** 최초 해제 경계를 보존하도록 서버에서 확정한 해제 시각을 전달한다. */
data class DisableAccountBidNoticeAlertCommand(
    val accountId: Long,
    val bidNoticeId: Long,
    val disabledAt: OffsetDateTime,
)

/** 여러 공고 알림을 같은 서버 해제 시각으로 끈다. bidNoticeIds가 null이면 계정의 켜진 알림 전부가 대상이다. */
data class DisableAccountBidNoticeAlertsCommand(
    val accountId: Long,
    val bidNoticeIds: Set<Long>?,
    val disabledAt: OffsetDateTime,
)

/** 계정과 공고를 함께 지정해 다른 계정의 등록 행을 읽지 않게 한다. */
data class AccountBidNoticeAlertReadQuery(
    val accountId: Long,
    val bidNoticeId: Long,
)

/** 알림을 끄거나 공고가 삭제되면 비활성으로 보며, 등록 시각은 마지막으로 알림을 켠 시각을 보존한다. */
data class AccountBidNoticeAlertRecord(
    val bidNoticeId: Long,
    val active: Boolean,
    val registeredAt: OffsetDateTime,
)
