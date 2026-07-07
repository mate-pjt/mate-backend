package kr.co.mate.mate_api.application.port.out.bid.collectionrun.command

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import java.time.OffsetDateTime

/**
 * 수집 실행 작업 완료 처리를 persistence adapter로 요청하는 command다.
 */
data class NaraCollectionRunOperationCompleteSaveCommand(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val completedAt: OffsetDateTime,
)
