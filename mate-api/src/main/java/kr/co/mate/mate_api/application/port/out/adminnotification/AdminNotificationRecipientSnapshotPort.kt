package kr.co.mate.mate_api.application.port.out.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import java.time.OffsetDateTime

/** 대상 존재·요약과 전체 계정 명단을 같은 SQL snapshot에서 확정한다. */
interface AdminNotificationRecipientSnapshotPort {
    /**
     * 자격을 만족하는 계정 전체를 하나의 INSERT SELECT로 저장한다.
     * @param command 실제 대상 방식/ID, 같은 거래에서 확보한 발송 ID와 기준시각
     * @param budget 거래의 남은 실행 시간
     * @return 같은 조회의 targetExists/summary와 실제 저장 건수. 회사 존재와 구성원 0명은 구분된다.
     */
    fun copy(
        command: CopyAdminNotificationRecipientsCommand,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationSnapshotResult
}

/** 명단을 처음 복사할 요청이다. 클라이언트 명단/예상 수를 받지 않는다. */
data class CopyAdminNotificationRecipientsCommand(
    val dispatchId: Long,
    val target: AdminNotificationTarget,
    val now: OffsetDateTime,
)

/** 명단 복사가 읽은 단일 상태의 대상 존재/요약/저장 건수다. summary null은 선택 대상 부재다. */
data class AdminNotificationSnapshotResult(
    val targetExists: Boolean,
    val summary: String?,
    val recipientCount: Long,
)
