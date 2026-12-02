package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.SelectLimitPercentStep
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 최신 automatic target과 공고 지정 manual request를 읽고 payload/job/run 상관관계를 검산한다. */
@Component
internal class BidNoticeBaseAmountSectionAttemptFactsReader(
    private val dsl: DSLContext,
) {
    /** 두 시도 종류를 같은 run/id 순서로 비교해 최신 후보 하나만 반환한다. */
    fun findLatest(bidNoticeId: Long): BidNoticeBaseAmountAttemptFacts? =
        listOfNotNull(findLatestAutomatic(bidNoticeId), findLatestManual(bidNoticeId))
            .maxWithOrNull(compareBy<BidNoticeBaseAmountAttemptFacts>({ it.collectionRunId }, { it.id }))

    /** 최신 후보의 terminal lifecycle과 직접 연결된 payload/job 상관관계를 C006 경계로 검산한다. */
    fun validate(attempt: BidNoticeBaseAmountAttemptFacts) {
        validateRun(attempt)
        if (attempt.kind == BidNoticeBaseAmountAttemptKind.MANUAL) validateManual(attempt) else validateAutomatic(attempt)
    }

    private fun findLatestAutomatic(bidNoticeId: Long): BidNoticeBaseAmountAttemptFacts? {
        val target = BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS
        return baseAttemptQuery(
            dsl
                .select(
                    target.ID,
                    target.COLLECTION_RUN_ID,
                    target.REQUEST_KEY,
                    target.SOURCE_PAYLOAD_ID,
                    target.EXTERNAL_FAILURE_EVENT_ID,
                    target.UPDATED_AT,
                    NARA_COLLECTION_RUNS.STATUS,
                    NARA_COLLECTION_RUN_OPERATIONS.STATUS,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_RUN_ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_KEY,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                ).from(target)
                .join(NARA_COLLECTION_RUNS)
                .on(NARA_COLLECTION_RUNS.ID.eq(target.COLLECTION_RUN_ID))
                .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
                .leftJoin(NARA_COLLECTION_RUN_OPERATIONS)
                .on(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(target.COLLECTION_RUN_ID))
                .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(BASE_AMOUNT_OPERATION))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
                .leftJoin(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
                .on(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID.eq(target.SOURCE_PAYLOAD_ID))
                .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .leftJoin(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(
                        BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID,
                    ),
                ).and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                .where(target.BID_NOTICE_ID.eq(bidNoticeId))
                .and(target.TARGET_TYPE.eq(BASE_AMOUNT_TARGET))
                .orderBy(target.COLLECTION_RUN_ID.desc(), target.ID.desc())
                .limit(1),
        ) { row ->
            BidNoticeBaseAmountAttemptFacts(
                kind = BidNoticeBaseAmountAttemptKind.AUTOMATIC,
                id = required(row[target.ID], "기초금액 target ID가 없습니다."),
                collectionRunId = required(row[target.COLLECTION_RUN_ID], "기초금액 target run ID가 없습니다."),
                requestKey = required(row[target.REQUEST_KEY], "기초금액 target request key가 없습니다."),
                sourcePayloadId = row[target.SOURCE_PAYLOAD_ID],
                externalFailure = row[target.EXTERNAL_FAILURE_EVENT_ID] != null,
                updatedAt = required(row[target.UPDATED_AT], "기초금액 target 수정시각이 없습니다."),
                manualStatus = null,
                processingJobId = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID],
                payloadProcessingJobId = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID],
                payloadManualRequestId = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID],
                payloadId = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID],
                payloadCollectionRunId = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_RUN_ID],
                payloadRequestKey = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_KEY],
                fetchedAt = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT],
                joinedJobId = row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID],
                jobStatus = row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS]?.let(::jobStatus),
                runStatus = enumValue(required(row[NARA_COLLECTION_RUNS.STATUS], "기초금액 target run 상태가 없습니다.")),
                operationStatus =
                    row[NARA_COLLECTION_RUN_OPERATIONS.STATUS]?.let {
                        enumValue<NaraCollectionRunOperationStatus>(it)
                    },
            )
        }
    }

    private fun findLatestManual(bidNoticeId: Long): BidNoticeBaseAmountAttemptFacts? {
        val manual = BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS
        return baseAttemptQuery(
            dsl
                .select(
                    manual.ID,
                    manual.COLLECTION_RUN_ID,
                    manual.REQUEST_KEY,
                    manual.STATUS,
                    manual.PROCESSING_JOB_ID,
                    manual.COMPLETED_AT,
                    manual.UPDATED_AT,
                    NARA_COLLECTION_RUNS.STATUS,
                    NARA_COLLECTION_RUN_OPERATIONS.STATUS,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_RUN_ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_KEY,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                ).from(manual)
                .join(NARA_COLLECTION_RUNS)
                .on(NARA_COLLECTION_RUNS.ID.eq(manual.COLLECTION_RUN_ID))
                .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
                .leftJoin(NARA_COLLECTION_RUN_OPERATIONS)
                .on(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(manual.COLLECTION_RUN_ID))
                .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(BASE_AMOUNT_OPERATION))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
                .leftJoin(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
                .on(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID.eq(manual.ID))
                .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .leftJoin(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(manual.PROCESSING_JOB_ID))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                .where(manual.BID_NOTICE_ID.eq(bidNoticeId))
                .and(manual.TARGET_TYPE.eq(BASE_AMOUNT_TARGET))
                .orderBy(manual.COLLECTION_RUN_ID.desc(), manual.ID.desc())
                .limit(1),
        ) { row ->
            val status = enumValue<BidNoticeBaseAmountManualCollectionStatus>(required(row[manual.STATUS], "수동 기초금액 상태가 없습니다."))
            BidNoticeBaseAmountAttemptFacts(
                kind = BidNoticeBaseAmountAttemptKind.MANUAL,
                id = required(row[manual.ID], "수동 기초금액 요청 ID가 없습니다."),
                collectionRunId = required(row[manual.COLLECTION_RUN_ID], "수동 기초금액 run ID가 없습니다."),
                requestKey = required(row[manual.REQUEST_KEY], "수동 기초금액 request key가 없습니다."),
                sourcePayloadId = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID],
                externalFailure = status == BidNoticeBaseAmountManualCollectionStatus.FAILED && row[manual.PROCESSING_JOB_ID] == null,
                updatedAt = required(row[manual.UPDATED_AT], "수동 기초금액 수정시각이 없습니다."),
                manualStatus = status,
                processingJobId = row[manual.PROCESSING_JOB_ID],
                payloadProcessingJobId = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID],
                payloadManualRequestId = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID],
                payloadId = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID],
                payloadCollectionRunId = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_RUN_ID],
                payloadRequestKey = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_KEY],
                fetchedAt = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT],
                joinedJobId = row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID],
                jobStatus = row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS]?.let(::jobStatus),
                runStatus = enumValue(required(row[NARA_COLLECTION_RUNS.STATUS], "수동 기초금액 run 상태가 없습니다.")),
                operationStatus =
                    row[NARA_COLLECTION_RUN_OPERATIONS.STATUS]?.let {
                        enumValue<NaraCollectionRunOperationStatus>(it)
                    },
                completedAt = row[manual.COMPLETED_AT],
            )
        }
    }

    private fun <R : Record> baseAttemptQuery(
        query: SelectLimitPercentStep<R>,
        mapper: (R) -> BidNoticeBaseAmountAttemptFacts,
    ): BidNoticeBaseAmountAttemptFacts? = query.fetchOne(mapper)

    private fun validateRun(attempt: BidNoticeBaseAmountAttemptFacts) {
        val operation = attempt.operationStatus ?: consistencyError("BASE_AMOUNT run operation이 없습니다. runId=${attempt.collectionRunId}")
        if (attempt.runStatus != NaraCollectionRunStatus.RUNNING && operation in nonTerminalOperations) {
            consistencyError("terminal run에 non-terminal BASE_AMOUNT operation이 연결됐습니다. runId=${attempt.collectionRunId}")
        }
        if (attempt.runStatus == NaraCollectionRunStatus.COMPLETED && operation != NaraCollectionRunOperationStatus.COMPLETED) {
            consistencyError("완료 run의 BASE_AMOUNT operation이 완료 상태가 아닙니다. runId=${attempt.collectionRunId}")
        }
        if (attempt.runStatus == NaraCollectionRunStatus.FAILED && operation == NaraCollectionRunOperationStatus.COMPLETED) {
            consistencyError("실패 run에 완료된 BASE_AMOUNT operation이 연결됐습니다. runId=${attempt.collectionRunId}")
        }
    }

    private fun validateAutomatic(attempt: BidNoticeBaseAmountAttemptFacts) {
        if (attempt.externalFailure && attempt.sourcePayloadId != null) {
            consistencyError("자동 기초금액 target에 payload와 외부 실패가 함께 연결됐습니다. targetId=${attempt.id}")
        }
        validatePayloadCorrelation(attempt, expectedManualRequestId = null)
        if (attempt.operationStatus in terminalOperations && attempt.sourcePayloadId == null && !attempt.externalFailure) {
            consistencyError("terminal 자동 기초금액 시도에 payload 또는 실패 근거가 없습니다. targetId=${attempt.id}")
        }
        if (attempt.operationStatus == NaraCollectionRunOperationStatus.COMPLETED &&
            (attempt.externalFailure || attempt.jobStatus != NaraSourcePayloadJobStatus.PROCESSED)
        ) {
            consistencyError("완료된 자동 기초금액 시도의 outcome이 성공과 일치하지 않습니다. targetId=${attempt.id}")
        }
        if (
            attempt.operationStatus in terminalOperations &&
            attempt.sourcePayloadId != null &&
            attempt.jobStatus !in terminalJobStatuses
        ) {
            consistencyError("terminal 자동 기초금액 시도에 non-terminal Job이 연결됐습니다. targetId=${attempt.id}")
        }
    }

    private fun validateManual(attempt: BidNoticeBaseAmountAttemptFacts) {
        val status = required(attempt.manualStatus, "수동 기초금액 상태가 없습니다.")
        validatePayloadCorrelation(attempt, expectedManualRequestId = attempt.id)
        when (status) {
            BidNoticeBaseAmountManualCollectionStatus.PENDING ->
                requireManual(
                    attempt,
                    attempt.processingJobId == null &&
                        attempt.sourcePayloadId == null &&
                        attempt.completedAt == null &&
                        attempt.operationStatus == NaraCollectionRunOperationStatus.PENDING &&
                        attempt.runStatus == NaraCollectionRunStatus.RUNNING,
                    "PENDING 수동 요청에 처리 결과가 연결됐습니다.",
                )
            BidNoticeBaseAmountManualCollectionStatus.PROCESSING ->
                requireManual(
                    attempt,
                    attempt.completedAt == null &&
                        attempt.operationStatus == NaraCollectionRunOperationStatus.PENDING &&
                        attempt.runStatus == NaraCollectionRunStatus.RUNNING,
                    "PROCESSING 수동 요청의 run lifecycle이 일치하지 않습니다.",
                )
            BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED,
            BidNoticeBaseAmountManualCollectionStatus.NO_DATA,
            ->
                requireManual(
                    attempt,
                    attempt.completedAt != null &&
                        attempt.processingJobId != null &&
                        attempt.sourcePayloadId != null &&
                        attempt.jobStatus in successJobStatuses &&
                        (
                            status != BidNoticeBaseAmountManualCollectionStatus.NO_DATA ||
                                attempt.jobStatus == NaraSourcePayloadJobStatus.PROCESSED
                        ) &&
                        attempt.operationStatus == NaraCollectionRunOperationStatus.COMPLETED &&
                        attempt.runStatus == NaraCollectionRunStatus.COMPLETED,
                    "성공한 수동 요청의 payload/job/run 상관관계가 올바르지 않습니다.",
                )
            BidNoticeBaseAmountManualCollectionStatus.FAILED -> {
                val validExternalFailure = attempt.processingJobId == null && attempt.sourcePayloadId == null
                val validJobFailure =
                    attempt.processingJobId != null &&
                        attempt.sourcePayloadId != null &&
                        attempt.jobStatus in jobFailureStatuses
                requireManual(
                    attempt,
                    attempt.completedAt != null &&
                        (validExternalFailure || validJobFailure) &&
                        attempt.operationStatus in failureOperations &&
                        attempt.runStatus in failureRunStatuses,
                    "실패한 수동 요청의 payload/job/run 상관관계가 올바르지 않습니다.",
                )
            }
        }
    }

    private fun validatePayloadCorrelation(
        attempt: BidNoticeBaseAmountAttemptFacts,
        expectedManualRequestId: Long?,
    ) {
        if (attempt.sourcePayloadId == null) {
            if (
                attempt.processingJobId != null ||
                attempt.payloadId != null ||
                attempt.payloadCollectionRunId != null ||
                attempt.payloadRequestKey != null ||
                attempt.payloadManualRequestId != null ||
                attempt.payloadProcessingJobId != null ||
                attempt.fetchedAt != null ||
                attempt.joinedJobId != null ||
                attempt.jobStatus != null
            ) {
                consistencyError("payload 없는 기초금액 시도에 source 상관 row가 연결됐습니다. attemptId=${attempt.id}")
            }
            return
        }
        if (
            attempt.payloadId != attempt.sourcePayloadId ||
            attempt.payloadCollectionRunId != attempt.collectionRunId ||
            attempt.payloadRequestKey != attempt.requestKey ||
            attempt.payloadManualRequestId != expectedManualRequestId ||
            attempt.processingJobId == null ||
            attempt.payloadProcessingJobId != attempt.processingJobId ||
            attempt.joinedJobId != attempt.processingJobId ||
            attempt.jobStatus == null ||
            attempt.fetchedAt == null
        ) {
            consistencyError("기초금액 시도와 payload/job 상관관계가 올바르지 않습니다. attemptId=${attempt.id}")
        }
    }

    private fun requireManual(
        attempt: BidNoticeBaseAmountAttemptFacts,
        condition: Boolean,
        message: String,
    ) {
        if (!condition) consistencyError("$message requestId=${attempt.id}")
    }

    private fun jobStatus(value: String): NaraSourcePayloadJobStatus = enumValue(value)

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching { enumValueOf<T>(value) }
            .getOrElse { consistencyError("기초금액 facts enum 값이 올바르지 않습니다. value=$value") }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: consistencyError(message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private val nonTerminalOperations =
        setOf(NaraCollectionRunOperationStatus.PENDING, NaraCollectionRunOperationStatus.RUNNING)
    private val terminalOperations = NaraCollectionRunOperationStatus.entries.toSet() - nonTerminalOperations
    private val failureOperations =
        setOf(
            NaraCollectionRunOperationStatus.FAILED,
            NaraCollectionRunOperationStatus.PARTIALLY_FAILED,
            NaraCollectionRunOperationStatus.SKIPPED,
            NaraCollectionRunOperationStatus.ABORTED,
        )
    private val failureRunStatuses = setOf(NaraCollectionRunStatus.FAILED, NaraCollectionRunStatus.PARTIALLY_FAILED)
    private val jobFailureStatuses =
        setOf(NaraSourcePayloadJobStatus.FAILED, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
    private val successJobStatuses =
        setOf(NaraSourcePayloadJobStatus.PROCESSED, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
    private val terminalJobStatuses = successJobStatuses + NaraSourcePayloadJobStatus.FAILED

    private companion object {
        const val BASE_AMOUNT_TARGET = "BASE_AMOUNT"
        const val BASE_AMOUNT_OPERATION = "BASE_AMOUNT"
    }
}

internal enum class BidNoticeBaseAmountAttemptKind {
    AUTOMATIC,
    MANUAL,
}

internal data class BidNoticeBaseAmountAttemptFacts(
    val kind: BidNoticeBaseAmountAttemptKind,
    val id: Long,
    val collectionRunId: Long,
    val requestKey: String,
    val sourcePayloadId: Long?,
    val externalFailure: Boolean,
    val updatedAt: OffsetDateTime,
    val manualStatus: BidNoticeBaseAmountManualCollectionStatus?,
    val processingJobId: Long?,
    val payloadProcessingJobId: Long?,
    val payloadManualRequestId: Long?,
    val payloadId: Long?,
    val payloadCollectionRunId: Long?,
    val payloadRequestKey: String?,
    val fetchedAt: OffsetDateTime?,
    val joinedJobId: Long?,
    val jobStatus: NaraSourcePayloadJobStatus?,
    val runStatus: NaraCollectionRunStatus,
    val operationStatus: NaraCollectionRunOperationStatus?,
    val completedAt: OffsetDateTime? = null,
) {
    /** 수동 PENDING/PROCESSING은 request lifecycle을 우선하고 terminal은 저장된 operation 상태를 사용한다. */
    fun displayOperationStatus(): NaraCollectionRunOperationStatus? =
        when (manualStatus) {
            BidNoticeBaseAmountManualCollectionStatus.PENDING -> NaraCollectionRunOperationStatus.PENDING
            BidNoticeBaseAmountManualCollectionStatus.PROCESSING -> NaraCollectionRunOperationStatus.RUNNING
            null,
            BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED,
            BidNoticeBaseAmountManualCollectionStatus.NO_DATA,
            BidNoticeBaseAmountManualCollectionStatus.FAILED,
            -> operationStatus
        }
}
