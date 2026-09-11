package kr.co.mate.mate_api.application.port.input.adminnotification

/** 확정된 명단만 처리한다. 접속/STOMP 수신/읽음 여부는 전달 완료 조건이 아니다. */
interface ProcessAdminNotificationsUseCase {
    /**
     * 유한 실행 예산 안에서 후보를 순환하며 서버 알림을 저장한다.
     * @return commit된 전달·최종 실패/회수 수와 안전한 오류 집계. 미완료는 다음 실행에 남는다.
     * 실행 예산 뒤 새 claim은 금지하지만 이미 확보한 한 묶음은 각각 유한한 전달/복구 거래로 마무리한다.
     * 복구 저장마저 실패하면 lease 회수가 이어받는다. DB/연결/commit 지연을 강제 종료하는 보장은 아니다.
     */
    fun processDue(): AdminNotificationRunResult
}

/** 서버 저장 결과 집계이며 실제 수신자의 읽음 또는 전체 작업 완료를 의미하지 않는다. */
data class AdminNotificationRunResult(
    val checkedCandidates: Int,
    val deliveredRecipients: Long,
    val recoveredRecipients: Long,
    val failedBatches: Int,
)
