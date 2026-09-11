package kr.co.mate.mate_api.application.port.out.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationDispatchStatus
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import java.time.OffsetDateTime
import java.util.UUID

/** 키 확보와 확정 저장을 같은 application 거래에서 수행하는 출력 경계다. */
interface AdminNotificationDispatchPort {
    /**
     * 이미 접수한 키를 읽는다.
     * @param requestKey 정규화된 UUID
     * @param budget 같은 거래의 실행 예산
     * @return 저장 결과. 키가 아직 없으면 null
     */
    fun findByKey(
        requestKey: UUID,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationDispatchReadModel?

    /**
     * 실제 선택 ID와 최종 내용을 담은 요청 키를 확보한다.
     * @param command 실제 대상·내용·hash·신뢰 주체 및 기준시각
     * @param budget 거래 예산
     * @return 새로 확보한 발송 ID. 즉시 unique 경쟁의 패자이면 null
     */
    fun reserve(
        command: ReserveAdminNotificationDispatchCommand,
        budget: AdminNotificationDbBudget,
    ): Long?

    /**
     * 명단 복사 결과와 출처를 반영해 임시 접수 상태를 완성한다.
     * @param command 같은 거래에서 확보한 발송 ID와 실제 명단 저장 결과/확인한 출처
     * @param budget 거래 예산
     * @return 최종 확정 행. 업무 시각은 정밀 commit 시각이 아니다.
     * 준비 상태의 행을 정확히 하나 갱신하지 못하거나 DB 저장이 실패하면 거래 전체가 rollback된다.
     */
    fun finish(
        command: FinishAdminNotificationDispatchCommand,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationDispatchReadModel

    /**
     * 현재 발송 한 행을 읽거나 처리 순서의 첫 잠금을 확보한다.
     * @param id 양수 발송 ID
     * @param lock true이면 이후 recipient 변경에 앞서 dispatch 행을 잠근다.
     * @param budget 거래 예산
     * @return 저장 행 또는 부재 null
     */
    fun find(
        id: Long,
        lock: Boolean,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationDispatchReadModel?
}

/** 명단 저장 전 키 소유권 확보 입력이다. source는 이후 확인하므로 아직 넣지 않는다. */
data class ReserveAdminNotificationDispatchCommand(
    val requestKey: UUID,
    val requestHash: String,
    val target: AdminNotificationTarget,
    val content: AdminNotificationContent,
    val actor: AdminNotificationActor,
    val now: OffsetDateTime,
)

/** 같은 거래에서 실제 저장한 총원/요약과 확인한 출처다. */
data class FinishAdminNotificationDispatchCommand(
    val dispatchId: Long,
    val recipientCount: Long,
    val targetSummary: String,
    val source: AdminNotificationTemplateReadModel?,
)

/** 목록에 필요한 열만 읽은 저장 요약이다. */
data class AdminNotificationDispatchSummaryReadModel(
    val id: Long,
    val target: AdminNotificationTarget,
    val targetSummary: String,
    val title: String,
    val sourceTemplateId: Long?,
    val sourceTemplateName: String?,
    val sourceTemplateRevision: Long?,
    val actor: AdminNotificationActor,
    val confirmedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
    val recipientCount: Long,
    val deliveredCount: Long,
    val failedCount: Long,
    val status: AdminNotificationDispatchStatus,
    val revision: Long,
)

/** 상세/중복 판정에 필요한 저장 snapshot이다. hash는 HTTP로 내보내지 않는다. */
data class AdminNotificationDispatchReadModel(
    val summary: AdminNotificationDispatchSummaryReadModel,
    val body: String,
    val actionPath: String?,
    val requestKey: UUID,
    val requestHash: String,
)
