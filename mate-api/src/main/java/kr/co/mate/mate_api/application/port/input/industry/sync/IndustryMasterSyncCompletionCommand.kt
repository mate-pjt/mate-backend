package kr.co.mate.mate_api.application.port.input.industry.sync

/** 정확히 이 변경 번호의 FULL 입력을 완료 요청한다. 자동 재기준화·force 옵션은 없다. */
data class IndustryMasterSyncCompletionCommand(
    val syncRunId: Long,
    val expectedRunRevision: Long,
)
