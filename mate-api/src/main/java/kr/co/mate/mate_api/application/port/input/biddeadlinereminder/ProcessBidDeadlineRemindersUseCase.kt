package kr.co.mate.mate_api.application.port.input.biddeadlinereminder

/** 한 실행의 후보 방문 수, 커밋된 신규 알림 수, 수신자 재확인 제외 수와 실패 묶음 수다. */
data class BidDeadlineReminderRunResult(
    val checkedCandidates: Int,
    val createdNotifications: Int,
    val excludedRecipients: Int,
    val failedBatches: Int,
)

/** scheduler 유무와 관계없이 제한된 미전달 알림을 복구하는 입력 계약이다. */
interface ProcessBidDeadlineRemindersUseCase {
    /**
     * 도래한 공통 간격을 제한된 후보·수신자 묶음로 처리한다.
     * 예정 시각은 포함하고 현재 마감 시각부터는 제외한다. 등록·규칙·마감 적용 시작은 예정 시각 이하여야 한다.
     * 같은 계정·공고·마감·환산 분은 기존 알림과 전달 기록이 함께 일치할 때만 중복 성공으로 취급한다.
     * 실패 묶음은 롤백하고 다른 후보를 처리한다. 다음 호출은 조회 위치를 초기화하여 아직 유효한 미전달을 재확인한다.
     * @return 독립 트랜잭션의 커밋 후 집계한 결과. 후보가 없으면 모든 수가 0이다.
     * DB 실패는 failedBatches에 포함하며 이미 커밋된 다른 묶음은 보존한다.
     */
    fun processDue(): BidDeadlineReminderRunResult
}
