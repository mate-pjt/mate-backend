package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.SourcePayloadProcessingPort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadClaimCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadRecoveryCandidateQuery
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result.SourcePayloadClaimResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadFailureResolutionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeSourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOAD_FAILURES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.Query
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

@Repository
class SourcePayloadProcessingPersistenceAdapter(
    private val dsl: DSLContext,
) : SourcePayloadProcessingPort {
    private val jsonMapper = JsonMapper.builder().build()

    /**
     * recovery scheduler가 다시 제출할 원문 JSON 저장 데이터 ID를 조회한다.
     *
     * 여기서 조회된 후보도 실제 처리 전에 claim을 다시 통과해야 하므로 scheduler와 event가 같은 ID를 동시에 제출해도 안전하다.
     */
    override fun findRecoveryCandidateIds(query: SourcePayloadRecoveryCandidateQuery): List<Long> =
        dsl
            .select(BID_NOTICE_SOURCE_PAYLOADS.ID)
            .from(BID_NOTICE_SOURCE_PAYLOADS)
            .where(BID_NOTICE_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .and(recoveryCandidateCondition(query))
            .orderBy(
                // recovery는 처리 가능 후보를 공정하게 훑는 용도이므로 생성 순서대로 다시 제출한다.
                BID_NOTICE_SOURCE_PAYLOADS.CREATED_AT.asc(),
                BID_NOTICE_SOURCE_PAYLOADS.ID.asc(),
            ).limit(query.limit)
            .fetch(BID_NOTICE_SOURCE_PAYLOADS.ID)
            .filterNotNull()

    /**
     * 처리 가능한 원문 JSON 저장 데이터 한 건을 PROCESSING으로 바꾸고 작업권을 가져온다.
     *
     * UPDATE 조건에 상태와 stale 기준을 함께 넣어서 여러 서버가 동시에 호출해도 한 호출만 row를 반환한다.
     */
    override fun claim(command: SourcePayloadClaimCommand): SourcePayloadClaimResult? =
        dsl
            .update(BID_NOTICE_SOURCE_PAYLOADS)
            .set(BID_NOTICE_SOURCE_PAYLOADS.STATUS, SourcePayloadStatus.PROCESSING.name)
            .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_TOKEN, command.processingToken)
            .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_STARTED_AT, command.claimedAt)
            .set(
                BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_ATTEMPT_COUNT,
                DSL.coalesce(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_ATTEMPT_COUNT, 0).plus(1),
            ).set(BID_NOTICE_SOURCE_PAYLOADS.NEXT_RETRY_AT, null as java.time.OffsetDateTime?)
            .set(BID_NOTICE_SOURCE_PAYLOADS.UPDATED_AT, command.claimedAt)
            .where(BID_NOTICE_SOURCE_PAYLOADS.ID.eq(command.sourcePayloadId))
            .and(BID_NOTICE_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .and(claimableCondition(command))
            .returning()
            .fetchOne()
            ?.toClaimResult()

    /**
     * 완료 저장 트랜잭션 안에서 현재 작업권이 아직 유효한지 확인하고 row를 잠근다.
     */
    override fun findClaimForUpdate(
        sourcePayloadId: Long,
        processingToken: UUID,
    ): SourcePayloadClaimResult? =
        dsl
            .selectFrom(BID_NOTICE_SOURCE_PAYLOADS)
            .where(BID_NOTICE_SOURCE_PAYLOADS.ID.eq(sourcePayloadId))
            .and(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_TOKEN.eq(processingToken))
            .and(BID_NOTICE_SOURCE_PAYLOADS.STATUS.eq(SourcePayloadStatus.PROCESSING.name))
            .and(BID_NOTICE_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne { record -> record.toClaimResult() }

    @Transactional
    override fun saveFailures(commands: List<SourcePayloadFailureSaveCommand>) {
        if (commands.isEmpty()) return

        val queries = commands.map { it.toUpsertFailureQuery() }

        dsl.batch(queries).execute()
    }

    override fun complete(command: SourcePayloadCompleteCommand): Boolean =
        dsl
            .update(BID_NOTICE_SOURCE_PAYLOADS)
            .set(BID_NOTICE_SOURCE_PAYLOADS.STATUS, command.status.name)
            .set(BID_NOTICE_SOURCE_PAYLOADS.SUCCEEDED_ITEM_COUNT, command.succeededItemCount)
            .set(BID_NOTICE_SOURCE_PAYLOADS.FAILED_ITEM_COUNT, command.failedItemCount)
            .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSED_AT, command.completedAt)
            .set(BID_NOTICE_SOURCE_PAYLOADS.ERROR_MESSAGE, null as String?)
            .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_TOKEN, null as UUID?)
            .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_STARTED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_SOURCE_PAYLOADS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_SOURCE_PAYLOADS.UPDATED_AT, command.completedAt)
            .whereProcessingOwner(command.sourcePayloadId, command.processingToken)
            .execute() == 1

    override fun markRetryWait(command: SourcePayloadMarkRetryWaitCommand): Boolean =
        dsl
            .update(BID_NOTICE_SOURCE_PAYLOADS)
            .set(BID_NOTICE_SOURCE_PAYLOADS.STATUS, SourcePayloadStatus.RETRY_WAIT.name)
            .set(BID_NOTICE_SOURCE_PAYLOADS.ERROR_MESSAGE, command.errorMessage)
            .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_TOKEN, null as UUID?)
            .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_STARTED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_SOURCE_PAYLOADS.NEXT_RETRY_AT, command.nextRetryAt)
            .set(BID_NOTICE_SOURCE_PAYLOADS.UPDATED_AT, command.updatedAt)
            .whereProcessingOwner(command.sourcePayloadId, command.processingToken)
            .execute() == 1

    override fun markFailed(command: SourcePayloadMarkFailedCommand): Boolean =
        dsl
            .update(BID_NOTICE_SOURCE_PAYLOADS)
            .set(BID_NOTICE_SOURCE_PAYLOADS.STATUS, SourcePayloadStatus.FAILED.name)
            .set(BID_NOTICE_SOURCE_PAYLOADS.ERROR_MESSAGE, command.errorMessage)
            .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSED_AT, command.failedAt)
            .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_TOKEN, null as UUID?)
            .set(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_STARTED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_SOURCE_PAYLOADS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_SOURCE_PAYLOADS.UPDATED_AT, command.failedAt)
            .whereProcessingOwner(command.sourcePayloadId, command.processingToken)
            .execute() == 1

    private fun claimableCondition(command: SourcePayloadClaimCommand) =
        BID_NOTICE_SOURCE_PAYLOADS.STATUS
            .eq(SourcePayloadStatus.RECEIVED.name)
            .or(
                BID_NOTICE_SOURCE_PAYLOADS.STATUS
                    .eq(SourcePayloadStatus.RETRY_WAIT.name)
                    .and(BID_NOTICE_SOURCE_PAYLOADS.NEXT_RETRY_AT.le(command.claimedAt)),
            ).or(
                BID_NOTICE_SOURCE_PAYLOADS.STATUS
                    .eq(SourcePayloadStatus.PROCESSING.name)
                    .and(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_STARTED_AT.le(command.staleStartedBefore)),
            )

    private fun recoveryCandidateCondition(query: SourcePayloadRecoveryCandidateQuery) =
        BID_NOTICE_SOURCE_PAYLOADS.STATUS
            .eq(SourcePayloadStatus.RECEIVED.name)
            .or(
                BID_NOTICE_SOURCE_PAYLOADS.STATUS
                    .eq(SourcePayloadStatus.RETRY_WAIT.name)
                    .and(BID_NOTICE_SOURCE_PAYLOADS.NEXT_RETRY_AT.le(query.now)),
            ).or(
                BID_NOTICE_SOURCE_PAYLOADS.STATUS
                    .eq(SourcePayloadStatus.PROCESSING.name)
                    .and(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_STARTED_AT.le(query.staleStartedBefore)),
            )

    private fun org.jooq.UpdateSetMoreStep<BidNoticeSourcePayloadsRecord>.whereProcessingOwner(
        sourcePayloadId: Long,
        processingToken: UUID,
    ) = where(BID_NOTICE_SOURCE_PAYLOADS.ID.eq(sourcePayloadId))
        .and(BID_NOTICE_SOURCE_PAYLOADS.PROCESSING_TOKEN.eq(processingToken))
        .and(BID_NOTICE_SOURCE_PAYLOADS.STATUS.eq(SourcePayloadStatus.PROCESSING.name))
        .and(BID_NOTICE_SOURCE_PAYLOADS.DELETED_AT.isNull)

    private fun SourcePayloadFailureSaveCommand.toUpsertFailureQuery(): Query =
        dsl
            .insertInto(BID_NOTICE_SOURCE_PAYLOAD_FAILURES)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ITEM_INDEX, itemIndex)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_CODE, errorCode)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_FIELD, errorField)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_MESSAGE, errorMessage)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toJsonbString()))
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.RESOLUTION_STATUS, SourcePayloadFailureResolutionStatus.OPEN.name)
            .onConflict(
                BID_NOTICE_SOURCE_PAYLOAD_FAILURES.SOURCE_PAYLOAD_ID,
                BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ITEM_INDEX,
            ).doUpdate()
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_CODE, errorCode)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_FIELD, errorField)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_MESSAGE, errorMessage)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toJsonbString()))
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.RESOLUTION_STATUS, SourcePayloadFailureResolutionStatus.OPEN.name)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.RESOLVED_AT, null as java.time.OffsetDateTime?)
            .set(
                BID_NOTICE_SOURCE_PAYLOAD_FAILURES.UPDATED_AT,
                DSL.field("CURRENT_TIMESTAMP", BID_NOTICE_SOURCE_PAYLOAD_FAILURES.UPDATED_AT.dataType),
            )

    private fun BidNoticeSourcePayloadsRecord.toClaimResult(): SourcePayloadClaimResult =
        SourcePayloadClaimResult(
            id = required(id, "처리할 원문 JSON 저장 데이터 id가 없습니다."),
            processingToken = required(processingToken, "처리할 원문 JSON 저장 데이터 processingToken이 없습니다."),
            payloadJson = payloadJson.toJsonNode("처리할 원문 JSON이 올바르지 않습니다."),
            itemCount = required(itemCount, "처리할 원문 JSON 저장 데이터 itemCount가 없습니다."),
            status = status.toStatus(),
            processingAttemptCount = required(processingAttemptCount, "처리할 원문 JSON 저장 데이터 시도 횟수가 없습니다."),
            processingStartedAt = required(processingStartedAt, "처리할 원문 JSON 저장 데이터 시작 시각이 없습니다."),
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation.toCollectionOperation(),
        )

    private fun JSONB?.toJsonNode(message: String): JsonNode {
        val json = required(this, message).data()

        return try {
            jsonMapper.readTree(json)
        } catch (exception: JacksonException) {
            persistenceError(message)
        }
    }

    private fun String?.toStatus(): SourcePayloadStatus =
        try {
            SourcePayloadStatus.valueOf(required(this, "처리할 원문 JSON 저장 데이터 상태가 없습니다."))
        } catch (exception: IllegalArgumentException) {
            persistenceError("처리할 원문 JSON 저장 데이터 상태가 올바르지 않습니다.")
        }

    private fun String?.toCollectionOperation(): NaraCollectionRunOperation? {
        val value = this ?: return null

        return try {
            NaraCollectionRunOperation.valueOf(value)
        } catch (exception: IllegalArgumentException) {
            persistenceError("처리할 원문 JSON 저장 데이터의 수집 작업 이름이 올바르지 않습니다. operation=$value")
        }
    }

    private fun JsonNode.toJsonbString(): String = toString()

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
