package kr.co.mate.mate_api.application.port.out.bid.collectionrun.command

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import java.time.OffsetDateTime

/** 수집 작업 실패와 후속 작업 중단을 같은 DB transaction에서 저장하기 위한 값이다. */
data class NaraCollectionRunOperationFailureSaveCommand(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val errorCode: String,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
)
