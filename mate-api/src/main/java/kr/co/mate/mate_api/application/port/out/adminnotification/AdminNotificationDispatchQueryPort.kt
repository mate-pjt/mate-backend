package kr.co.mate.mate_api.application.port.out.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationDispatchStatus
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationRecipientStatus

/** 목록에서는 긴 본문을 읽지 않고 명단은 유한 cursor로 읽는다. */
interface AdminNotificationDispatchQueryPort {
    /**
     * 명단 조회에 앞서 발송의 존재만 확인한다.
     * @param dispatchId 양수 발송 ID
     * @param budget 같은 읽기 거래의 예산
     * @return 발송이 있으면 true, 없으면 false. 본문과 요청 hash는 읽지 않는다.
     */
    fun exists(
        dispatchId: Long,
        budget: AdminNotificationDbBudget,
    ): Boolean

    /**
     * 확정 최신순 요약 page를 읽는다.
     * @param status null이면 전체 상태
     * @param size 1~50의 page 크기
     * @param offset Long 산술로 계산한 음수가 아닌 offset
     * @param budget 같은 읽기 거래의 예산
     * @return 현재 필터의 요약. 없으면 빈 목록
     */
    fun list(
        status: AdminNotificationDispatchStatus?,
        size: Int,
        offset: Long,
        budget: AdminNotificationDbBudget,
    ): List<AdminNotificationDispatchSummaryReadModel>

    /**
     * 목록과 같은 필터의 총원을 센다.
     * @param status null이면 전체 상태
     * @param budget 같은 읽기 거래의 예산
     * @return 발송 건수. 없으면 0
     */
    fun count(
        status: AdminNotificationDispatchStatus?,
        budget: AdminNotificationDbBudget,
    ): Long

    /**
     * 확정 명단의 처리 상태를 읽는다.
     * @param query ID/cursor/필터와 최대 101건의 다음 page 확인용 한도
     * @param budget 같은 거래의 예산
     * @return 계정 ID 오름차순 행. 일치 행이 없으면 빈 목록
     */
    fun recipients(
        query: AdminNotificationRecipientReadQuery,
        budget: AdminNotificationDbBudget,
    ): List<AdminNotificationRecipientReadModel>
}

/** cursor 이후 명단 행을 유한하게 읽는 저장 입력이다. */
data class AdminNotificationRecipientReadQuery(
    val dispatchId: Long,
    val afterAccountId: Long?,
    val status: AdminNotificationRecipientStatus?,
    val limit: Int,
)

/** 조회 전용 처리 상태다. 본문/계정 프로필을 포함하지 않는다. */
data class AdminNotificationRecipientReadModel(
    val accountId: Long,
    val status: AdminNotificationRecipientStatus,
    val attemptCount: Int,
    val totalAttemptCount: Long,
    val failureCode: String?,
)
