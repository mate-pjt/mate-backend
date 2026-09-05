package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultWholeSetPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultWholeSetFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetFinalizeResult
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetOutcome
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 수집 대상을 잠근 상태에서 모든 페이지가 준비됐는지 확인하고 자료 종류에 맞는 전체 목록을 저장한다. */
@Repository
class BidNoticeResultWholeSetPersistenceAdapter(
    private val dsl: DSLContext,
    private val participantWriter: BidNoticeResultParticipantWholeSetWriter,
    private val reserveWriter: BidNoticeResultReserveWholeSetWriter,
    private val stateStore: BidNoticeResultWholeSetStateStore,
) : BidNoticeResultWholeSetPort {
    override fun finalizeIfReady(command: BidNoticeResultWholeSetFinalizeCommand): BidNoticeResultWholeSetOutcome {
        val group = command.sourceOperation.semanticGroup
        if (group !in WHOLE_SET_GROUPS) return outcome(BidNoticeResultWholeSetFinalizeResult.NOT_APPLICABLE)
        val target =
            dsl
                .selectFrom(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.eq(command.targetId))
                .forUpdate()
                .fetchOne() ?: persistenceError("whole-set target을 찾을 수 없습니다.")
        val targetId = required(target.id, "whole-set target ID가 없습니다.")
        if (target.sourceOperation != command.sourceOperation.name) persistenceError("whole-set target operation이 다릅니다.")
        val expected = target.expectedPayloadCount ?: return outcome(BidNoticeResultWholeSetFinalizeResult.WAITING)
        val pages = loadPages(command.targetId)
        pageReadiness(pages, expected)?.let { return outcome(it) }

        val statuses = pages.map { it.envelopeStatus }.toSet()
        if (statuses == setOf(NO_ROWS)) {
            if (pages.size != 1 || pages.single().reportedTotalCount != 0) {
                return outcome(BidNoticeResultWholeSetFinalizeResult.CONTRACT_CONFLICT)
            }
            return outcome(stateStore.applyNoRows(resultIds(targetId, target.bidResultId), command, pages.single().fetchedAt))
        }
        if (statuses != setOf(HAS_ROWS)) return outcome(BidNoticeResultWholeSetFinalizeResult.CONTRACT_CONFLICT)
        val totalCounts = pages.map { it.reportedTotalCount }.toSet()
        if (totalCounts.size != 1 || pages.sumOf { it.succeededCount } != totalCounts.single()) {
            return outcome(BidNoticeResultWholeSetFinalizeResult.CONTRACT_CONFLICT)
        }
        return when (group) {
            BidNoticeResultSemanticGroup.PARTICIPANT -> participantWriter.finalize(target.bidResultId, command)
            BidNoticeResultSemanticGroup.RESERVE_PRICE -> reserveWriter.finalize(command)
            else -> outcome(BidNoticeResultWholeSetFinalizeResult.NOT_APPLICABLE)
        }
    }

    private fun outcome(decision: BidNoticeResultWholeSetFinalizeResult) = BidNoticeResultWholeSetOutcome(decision)

    private fun pageReadiness(
        pages: List<PageEvidence>,
        expected: Int,
    ): BidNoticeResultWholeSetFinalizeResult? {
        if (pages.size < expected) return BidNoticeResultWholeSetFinalizeResult.WAITING
        if (pages.size != expected || pages.map { it.pageNo }.toSet() != (1..expected).toSet()) {
            return BidNoticeResultWholeSetFinalizeResult.CONTRACT_CONFLICT
        }
        if (pages.any { it.targetPageCount != expected }) return BidNoticeResultWholeSetFinalizeResult.CONTRACT_CONFLICT
        if (pages.any { it.jobStatus !in TERMINAL_STATUSES }) return BidNoticeResultWholeSetFinalizeResult.WAITING
        if (pages.any { it.jobStatus == FAILED || it.jobStatus == PARTIALLY_PROCESSED }) {
            return BidNoticeResultWholeSetFinalizeResult.BLOCKED_BY_PAGE_FAILURE
        }
        if (pages.any { !it.hasObservation || it.failedCount != 0 || it.excludedCount != 0 }) {
            return BidNoticeResultWholeSetFinalizeResult.CONTRACT_CONFLICT
        }
        pages.forEach { page ->
            if (page.succeededCount + page.failedCount + page.excludedCount != page.itemCount) {
                return BidNoticeResultWholeSetFinalizeResult.CONTRACT_CONFLICT
            }
        }
        return null
    }

    private fun loadPages(targetId: Long): List<PageEvidence> =
        dsl
            .select(
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.ITEM_COUNT,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.FETCHED_AT,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.TARGET_PAGE_COUNT,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.SOURCE_PAYLOAD_ID,
                BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.ENVELOPE_STATUS,
                BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.REPORTED_TOTAL_COUNT,
                BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.SUCCEEDED_ITEM_COUNT,
                BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.FAILED_ITEM_COUNT,
                BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.EXCLUDED_ITEM_COUNT,
            ).from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .leftJoin(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS)
            .on(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.SOURCE_PAYLOAD_ID.eq(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID))
            .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.eq(targetId))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO, BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID)
            .fetch { row ->
                PageEvidence(
                    pageNo = required(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO], "pageNo가 없습니다."),
                    itemCount = required(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.ITEM_COUNT], "itemCount가 없습니다."),
                    fetchedAt = required(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.FETCHED_AT], "fetchedAt이 없습니다."),
                    targetPageCount = required(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.TARGET_PAGE_COUNT], "targetPageCount가 없습니다."),
                    jobStatus = required(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "Job 상태가 없습니다."),
                    hasObservation = row[BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.SOURCE_PAYLOAD_ID] != null,
                    envelopeStatus = row[BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.ENVELOPE_STATUS],
                    reportedTotalCount = row[BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.REPORTED_TOTAL_COUNT] ?: -1,
                    succeededCount = row[BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.SUCCEEDED_ITEM_COUNT] ?: -1,
                    failedCount = row[BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.FAILED_ITEM_COUNT] ?: -1,
                    excludedCount = row[BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.EXCLUDED_ITEM_COUNT] ?: -1,
                )
            }

    private fun resultIds(
        targetId: Long,
        directResultId: Long?,
    ): List<Long> =
        directResultId?.let(::listOf)
            ?: dsl
                .select(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID)
                .from(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID.eq(targetId))
                .orderBy(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID)
                .forUpdate()
                .fetch(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID)
                .map { resultId -> required(resultId, "whole-set snapshot result ID가 없습니다.") }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class PageEvidence(
        val pageNo: Int,
        val itemCount: Int,
        val fetchedAt: OffsetDateTime,
        val targetPageCount: Int,
        val jobStatus: String,
        val hasObservation: Boolean,
        val envelopeStatus: String?,
        val reportedTotalCount: Int,
        val succeededCount: Int,
        val failedCount: Int,
        val excludedCount: Int,
    )

    private companion object {
        val WHOLE_SET_GROUPS = setOf(BidNoticeResultSemanticGroup.PARTICIPANT, BidNoticeResultSemanticGroup.RESERVE_PRICE)
        val TERMINAL_STATUSES = setOf(PROCESSED, PARTIALLY_PROCESSED, FAILED)
        const val PROCESSED = "PROCESSED"
        const val PARTIALLY_PROCESSED = "PARTIALLY_PROCESSED"
        const val FAILED = "FAILED"
        const val HAS_ROWS = "HAS_ROWS"
        const val NO_ROWS = "NO_ROWS"
    }
}
