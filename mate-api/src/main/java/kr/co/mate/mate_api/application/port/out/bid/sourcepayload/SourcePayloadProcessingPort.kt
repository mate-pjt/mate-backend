package kr.co.mate.mate_api.application.port.out.bid.sourcepayload

import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadClaimCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadRecoveryCandidateQuery
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result.SourcePayloadClaimResult
import java.util.UUID

interface SourcePayloadProcessingPort {
    fun findRecoveryCandidateIds(query: SourcePayloadRecoveryCandidateQuery): List<Long>

    fun claim(command: SourcePayloadClaimCommand): SourcePayloadClaimResult?

    /**
     * 완료/실패 상태를 저장하기 직전에 호출하는 fencing 조회다.
     *
     * SELECT FOR UPDATE 잠금은 트랜잭션이 끝날 때 풀리므로 호출자는 반드시 더 큰 완료 저장 트랜잭션 안에서 사용해야 한다.
     */
    fun findClaimForUpdate(
        sourcePayloadId: Long,
        processingToken: UUID,
    ): SourcePayloadClaimResult?

    fun saveFailures(commands: List<SourcePayloadFailureSaveCommand>)

    fun complete(command: SourcePayloadCompleteCommand): Boolean

    fun markRetryWait(command: SourcePayloadMarkRetryWaitCommand): Boolean

    fun markFailed(command: SourcePayloadMarkFailedCommand): Boolean
}
