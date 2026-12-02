package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPageEvidencePort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultPageEvidenceCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultTerminalFailureCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_TARGET_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.Query
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 정규화된 page observation, failure와 whole-set staging 증거를 저장한다. */
@Repository
class BidNoticeResultPageEvidencePersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeResultPageEvidencePort {
    override fun save(command: BidNoticeResultPageEvidenceCommand) {
        saveObservation(command)
        command.targetId?.let { targetId -> saveTargetPayload(targetId, command.sourcePayloadId) }
        saveFailures(command)
        saveParticipantRows(command)
        saveReserveRows(command)
    }

    override fun recordTerminalFailure(command: BidNoticeResultTerminalFailureCommand) {
        val source =
            dsl
                .select(
                    BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID,
                    BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION,
                    BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID,
                ).from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
                .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PROCESSING_JOB_ID.eq(command.processingJobId))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .fetchOne() ?: return
        val targetId = source[BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID] ?: return
        val target =
            dsl
                .select(
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION,
                ).from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.eq(targetId))
                .forUpdate()
                .fetchOne() ?: persistenceError("실패한 BID_RESULT Job의 target을 찾을 수 없습니다.")
        val bidResultId = target[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID] ?: return
        val operation = required(source[BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION], "실패 원문의 operation이 없습니다.")
        if (operation != target[BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION]) {
            persistenceError("실패 원문과 target의 operation이 다릅니다.")
        }
        val updated =
            dsl
                .update(BID_NOTICE_RESULT_SOURCE_STATES)
                .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS, FETCH_FAILED)
                .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_VERSION_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_RESULT_SOURCE_STATES.CONTENT_FINGERPRINT, null as String?)
                .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVED_AT, command.failedAt)
                .set(BID_NOTICE_RESULT_SOURCE_STATES.COLLECTION_TARGET_ID, targetId)
                .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_PAYLOAD_ID, null as Long?)
                .set(BID_NOTICE_RESULT_SOURCE_STATES.ERROR_CODE, command.errorCode)
                .set(BID_NOTICE_RESULT_SOURCE_STATES.ERROR_MESSAGE, command.errorMessage.take(1000))
                .set(BID_NOTICE_RESULT_SOURCE_STATES.UPDATED_AT, command.failedAt)
                .where(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID.eq(bidResultId))
                .and(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION.eq(operation))
                .and(BID_NOTICE_RESULT_SOURCE_STATES.DELETED_AT.isNull)
                .execute()
        if (updated == 0) {
            val inserted =
                dsl
                    .insertInto(BID_NOTICE_RESULT_SOURCE_STATES)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID, bidResultId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION, operation)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS, FETCH_FAILED)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVED_AT, command.failedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.COLLECTION_TARGET_ID, targetId)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.ERROR_CODE, command.errorCode)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.ERROR_MESSAGE, command.errorMessage.take(1000))
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.CREATED_AT, command.failedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_STATES.UPDATED_AT, command.failedAt)
                    .onConflictDoNothing()
                    .execute()
            if (inserted != 1) persistenceError("BID_RESULT 최종 실패 source state를 저장할 수 없습니다.")
        } else if (updated != 1) {
            persistenceError("BID_RESULT 최종 실패 source state 갱신 건수가 올바르지 않습니다.")
        }
    }

    private fun saveObservation(command: BidNoticeResultPageEvidenceCommand) {
        val observation = command.observation
        val affected =
            dsl
                .insertInto(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.ENVELOPE_STATUS, observation.envelopeStatus.name)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.REPORTED_NUM_OF_ROWS, observation.reportedNumOfRows)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.REPORTED_TOTAL_COUNT, observation.reportedTotalCount)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.SUCCEEDED_ITEM_COUNT, observation.succeededItemCount)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.FAILED_ITEM_COUNT, observation.failedItemCount)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.EXCLUDED_ITEM_COUNT, observation.excludedItemCount)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.NORMALIZED_AT, command.normalizedAt)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.CREATED_AT, command.normalizedAt)
                .set(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.UPDATED_AT, command.normalizedAt)
                .onConflictDoNothing()
                .execute()
        if (affected !in 0..1) persistenceError("BID_RESULT observation 저장 건수가 올바르지 않습니다.")
    }

    private fun saveTargetPayload(
        targetId: Long,
        sourcePayloadId: Long,
    ) {
        val affected =
            dsl
                .insertInto(BID_NOTICE_RESULT_TARGET_PAYLOADS)
                .set(BID_NOTICE_RESULT_TARGET_PAYLOADS.TARGET_ID, targetId)
                .set(BID_NOTICE_RESULT_TARGET_PAYLOADS.SOURCE_PAYLOAD_ID, sourcePayloadId)
                .onConflictDoNothing()
                .execute()
        if (affected !in 0..1) persistenceError("BID_RESULT target-payload 연결 건수가 올바르지 않습니다.")
    }

    /** item 실패와 nullable exact 분류·회차 후보를 payload·item index 멱등 key로 함께 저장한다. */
    private fun saveFailures(command: BidNoticeResultPageEvidenceCommand) {
        val queries =
            command.failures.sortedBy { it.itemIndex }.map { failure ->
                dsl
                    .insertInto(BID_NOTICE_RESULT_SOURCE_FAILURES)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.ITEM_INDEX, failure.itemIndex)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.COLLECTION_TARGET_ID, failure.targetId)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.BID_NOTICE_ID, failure.bidNoticeId)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.BID_RESULT_ID, failure.bidResultId)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.BID_CLSFC_NO, failure.bidClassificationNo)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.RBID_NO, failure.rebidNo)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.ERROR_CODE, failure.errorCode)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.ERROR_FIELD, failure.errorField)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.ERROR_MESSAGE, failure.errorMessage.take(1000))
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(failure.rawItemJson.toString()))
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.RESOLUTION_STATUS, OPEN)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.CREATED_AT, command.normalizedAt)
                    .set(BID_NOTICE_RESULT_SOURCE_FAILURES.UPDATED_AT, command.normalizedAt)
                    .onConflictDoNothing()
            }
        executeIdempotentBatch(queries, "BID_RESULT item failure")
    }

    private fun saveParticipantRows(command: BidNoticeResultPageEvidenceCommand) {
        val queries =
            command.participantRows.sortedBy { it.sourceItemIndex }.map { row ->
                dsl
                    .insertInto(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.TARGET_ID, row.targetId)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.SOURCE_PAYLOAD_ID, row.sourcePayloadId)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.SOURCE_OPERATION, row.sourceOperation.name)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.SOURCE_PAGE_NO, row.sourcePageNo)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.SOURCE_ITEM_INDEX, row.sourceItemIndex)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.SOURCE_VERSION_AT, row.sourceVersionAt)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.BID_NOTICE_ID, row.resultKey.bidNoticeId)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.BID_CLSFC_NO, row.resultKey.bidClassificationNo)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.RBID_NO, row.resultKey.rebidNo)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.OPENING_RANK, row.openingRank)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.PARTICIPANT_BUSINESS_NO, row.participantBusinessNo)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.PARTICIPANT_NAME, row.participantName)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.PARTICIPANT_CEO_NAME, row.participantCeoName)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.BID_AMOUNT, row.bidAmount)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.BID_RATE, row.bidRate)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.BID_AT, row.bidAt)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.RESULT_REMARK, row.resultRemark)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.DRAW_NUMBER_1, row.drawNumber1)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.DRAW_NUMBER_2, row.drawNumber2)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.BID_PRICE_EVALUATION_VALUE, row.bidPriceEvaluationValue)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.TECHNICAL_NATURE_EVALUATION_VALUE, row.technicalNatureEvaluationValue)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.TECHNICAL_EVALUATION_VALUE, row.technicalEvaluationValue)
                    .set(BID_NOTICE_RESULT_PARTICIPANT_STAGING_ROWS.TOTAL_EVALUATION_AMOUNT_VALUE, row.totalEvaluationAmountValue)
                    .onConflictDoNothing()
            }
        executeIdempotentBatch(queries, "BID_RESULT participant staging")
    }

    private fun saveReserveRows(command: BidNoticeResultPageEvidenceCommand) {
        val queries =
            command.reserveRows.sortedBy { it.sourceItemIndex }.map { row ->
                dsl
                    .insertInto(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.TARGET_ID, row.targetId)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.SOURCE_PAYLOAD_ID, row.sourcePayloadId)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.SOURCE_OPERATION, row.sourceOperation.name)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.SOURCE_PAGE_NO, row.sourcePageNo)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.SOURCE_ITEM_INDEX, row.sourceItemIndex)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.BID_NOTICE_ID, row.resultKey.bidNoticeId)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.BID_CLSFC_NO, row.resultKey.bidClassificationNo)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.RBID_NO, row.resultKey.rebidNo)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.SOURCE_VERSION_AT, row.sourceVersionAt)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.SEQUENCE_NO, row.sequenceNo)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.CANDIDATE_PRICE, row.candidatePrice)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.SELECTED, row.selected)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.DRAW_COUNT, row.drawCount)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.WRITTEN_AT, row.writtenAt)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.PLANNED_PRICE, row.plannedPrice)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.BASE_AMOUNT, row.baseAmount)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.DECLARED_RESERVE_PRICE_COUNT, row.declaredReservePriceCount)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.WINNER_SELECTION_BASIS, row.winnerSelectionBasis)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.RESERVE_PRICE_OPENED_AT, row.reservePriceOpenedAt)
                    .set(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.BASE_AMOUNT_UPPER_COUNT, row.baseAmountUpperCount)
                    .set(
                        BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.PLANNED_PRICE_PURE_CONSTRUCTION_COST,
                        row.plannedPricePureConstructionCost,
                    ).onConflictDoNothing()
            }
        executeIdempotentBatch(queries, "BID_RESULT reserve staging")
    }

    private fun executeIdempotentBatch(
        queries: List<Query>,
        label: String,
    ) {
        if (queries.isEmpty()) return
        val counts = dsl.batch(queries).execute()
        if (counts.size != queries.size || counts.any { it !in 0..1 }) {
            persistenceError("$label batch 결과를 해석할 수 없습니다. counts=${counts.contentToString()}")
        }
    }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val OPEN = "OPEN"
        const val FETCH_FAILED = "FETCH_FAILED"
    }
}
