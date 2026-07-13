package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 현재 작업권을 가진 Job의 최종 상태와 item 처리 건수를 저장할 때 사용하는 값이다.
 */
data class NaraSourcePayloadJobCompleteCommand(
    val jobId: Long,
    val processingToken: UUID,
    val status: NaraSourcePayloadJobStatus,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
    val completedAt: OffsetDateTime,
    val errorMessage: String? = null,
)
