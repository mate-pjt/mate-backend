package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobExhaustedFailureCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobRecoveryCandidateQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobExhaustedCandidateResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobStateResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.util.UUID

/**
 * 나라장터 원문 JSON 처리 Job의 선점, 재시도, 완료 상태를 DB에 저장하는 출력 포트다.
 */
interface NaraSourcePayloadProcessingJobPort {
    /** 삭제된 행을 포함해 requestKey가 같은 기존 Job을 조회하고, 기존 결과면 duplicate=true로 반환한다. */
    fun findByRequestKeyIncludingDeleted(requestKey: String): NaraSourcePayloadJobInsertResult?

    /** 수동 요청 멱등 재접수에서 Job을 첫 잠금으로 사용하도록 requestKey 기준 기존 Job을 잠근다. */
    fun findByRequestKeyIncludingDeletedForUpdate(requestKey: String): NaraSourcePayloadJobInsertResult? = null

    /** stale 수동 요청과 연결된 Job을 첫 순서로 잠그고 현재 상태와 처리 건수를 반환한다. */
    fun findStateForUpdate(jobId: Long): NaraSourcePayloadJobStateResult? = null

    /** requestKey가 처음이면 Job을 만들고, 이미 있으면 삭제 여부를 포함한 기존 Job을 반환한다. */
    fun insertIfAbsent(command: NaraSourcePayloadJobInsertCommand): NaraSourcePayloadJobInsertResult

    /** Job에 맞는 처리 정책을 선택할 수 있도록 원문 처리 종류를 조회한다. */
    fun findPayloadType(jobId: Long): NaraSourcePayloadType?

    /** 처리 가능한 Job ID를 복구 제출 순서대로 조회한다. */
    fun findRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long>

    /** 최대 시도 횟수를 모두 사용한 복구 후보 ID를 생성 순서대로 조회한다. */
    fun findExhaustedRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long>

    /** 최대 시도 횟수를 모두 사용한 후보 한 건을 조건 재검증 후 잠근다. */
    fun findExhaustedRecoveryCandidateForUpdate(
        command: NaraSourcePayloadJobExhaustedFailureCommand,
    ): NaraSourcePayloadJobExhaustedCandidateResult?

    /** 잠근 최대 시도 소진 Job을 더 이상 재선점되지 않는 FAILED 상태로 바꾼다. */
    fun markExhaustedRecoveryCandidateFailed(command: NaraSourcePayloadJobExhaustedFailureCommand): Boolean

    /** 조건부 UPDATE 한 번으로 Job 처리권을 가져오고 새 processing token을 반환한다. */
    fun claim(command: NaraSourcePayloadJobClaimCommand): NaraSourcePayloadJobClaimResult?

    /**
     * 결과 확정 트랜잭션에서 현재 processing token이 유효한 Job을 잠가 조회한다.
     *
     * 호출자는 도메인 결과 저장과 Job 완료를 이 조회와 같은 트랜잭션에서 수행해야 한다.
     */
    fun findClaimForUpdate(
        jobId: Long,
        processingToken: UUID,
    ): NaraSourcePayloadJobClaimResult?

    /** 현재 token을 가진 Job의 처리 건수와 최종 상태를 저장한다. */
    fun complete(command: NaraSourcePayloadJobCompleteCommand): Boolean

    /** 일시적 시스템 오류가 난 Job을 다음 재시도 시각까지 대기시킨다. */
    fun markRetryWait(command: NaraSourcePayloadJobMarkRetryWaitCommand): Boolean

    /** 현재 token을 가진 Job을 자동 재시도하지 않는 FAILED 상태로 확정한다. */
    fun markFailed(command: NaraSourcePayloadJobMarkFailedCommand): Boolean
}
