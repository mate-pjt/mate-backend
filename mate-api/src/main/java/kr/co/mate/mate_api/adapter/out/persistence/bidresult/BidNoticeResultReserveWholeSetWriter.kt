package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultWholeSetFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetFinalizeResult
import kr.co.mate.mate_api.application.service.bid.bidresult.job.BidNoticeResultContentFingerprint
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeResultReservePriceStagingRowsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RESERVE_PRICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** reserve staging의 공통값과 선택적인 후보 sequence를 검증한 뒤 전체 목록을 교체한다. */
@Component
class BidNoticeResultReserveWholeSetWriter(
    private val dsl: DSLContext,
    private val fingerprint: BidNoticeResultContentFingerprint,
    private val stateStore: BidNoticeResultWholeSetStateStore,
) {
    fun finalize(command: BidNoticeResultWholeSetFinalizeCommand): BidNoticeResultWholeSetFinalizeResult {
        val rows =
            dsl
                .selectFrom(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS)
                .where(BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.TARGET_ID.eq(command.targetId))
                .orderBy(
                    BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.BID_NOTICE_ID,
                    BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.BID_CLSFC_NO,
                    BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.RBID_NO,
                    BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.SEQUENCE_NO,
                    BID_NOTICE_RESULT_RESERVE_PRICE_STAGING_ROWS.ID,
                ).fetch()
        if (rows.isEmpty()) persistenceError("reserve staging이 비어 있습니다.")
        var aggregate = BidNoticeResultWholeSetFinalizeResult.DUPLICATE
        rows.groupBy { Triple(it.bidNoticeId, it.bidClsfcNo, it.rbidNo) }.forEach { (key, groupRows) ->
            val result = finalizeGroup(command, key, groupRows)
            aggregate = combine(aggregate, result)
        }
        return aggregate
    }

    private fun finalizeGroup(
        command: BidNoticeResultWholeSetFinalizeCommand,
        key: Triple<Long?, String?, String?>,
        rows: List<BidNoticeResultReservePriceStagingRowsRecord>,
    ): BidNoticeResultWholeSetFinalizeResult {
        val declared = rows.map { it.declaredReservePriceCount }.toSet()
        val versions = rows.map { it.sourceVersionAt }.toSet()
        val commonHashes = rows.map { fingerprint.create(commonValues(it)) }.toSet()
        if (declared.size != 1 || versions.size != 1 || commonHashes.size != 1) {
            conflict("reserve 공통 증거가 서로 다릅니다.")
        }
        val candidateRows = validateCandidates(rows, declared.single())
        val resultId =
            resolveResult(
                required(key.first, "reserve 공고 ID가 없습니다."),
                required(key.second, "reserve 분류번호가 없습니다."),
                required(key.third, "reserve 재입찰번호가 없습니다."),
                command.finalizedAt,
            )
        val ordered = candidateRows.sortedBy { it.sequenceNo }
        val fingerprintRows = ordered.ifEmpty { rows }
        val hash = fingerprint.create(fingerprintRows.map(::rowValues))
        return stateStore.apply(
            resultId,
            command,
            required(versions.single(), "reserve version이 없습니다."),
            hash,
        ) {
            replacePrices(resultId, command, ordered)
            applyCommon(resultId, rows.first(), command.finalizedAt)
        }
    }

    private fun validateCandidates(
        rows: List<BidNoticeResultReservePriceStagingRowsRecord>,
        declaredCount: Int?,
    ): List<BidNoticeResultReservePriceStagingRowsRecord> {
        val candidateRows = rows.filter { it.sequenceNo != null && it.candidatePrice != null }
        if (candidateRows.isEmpty()) {
            if (rows.size != 1 || rows.any { it.sequenceNo != null || it.candidatePrice != null }) {
                conflict("reserve metadata-only 증거가 중복되거나 후보와 불완전하게 섞였습니다.")
            }
            return emptyList()
        }
        if (candidateRows.size != rows.size) conflict("reserve 후보와 metadata-only 증거가 섞였습니다.")

        val expected = declaredCount ?: candidateRows.size
        val sequences = candidateRows.map { required(it.sequenceNo, "reserve 순번이 없습니다.") }
        if (sequences.distinct().size != sequences.size || sequences.toSet() != (1..expected).toSet()) {
            conflict("reserve sequence가 중복되거나 누락됐습니다.")
        }
        return candidateRows
    }

    private fun resolveResult(
        bidNoticeId: Long,
        bidClassificationNo: String,
        rebidNo: String,
        now: OffsetDateTime,
    ): Long {
        dsl
            .insertInto(BID_NOTICE_RESULTS)
            .set(BID_NOTICE_RESULTS.BID_NOTICE_ID, bidNoticeId)
            .set(BID_NOTICE_RESULTS.BID_CLSFC_NO, bidClassificationNo)
            .set(BID_NOTICE_RESULTS.RBID_NO, rebidNo)
            .set(BID_NOTICE_RESULTS.RESULT_STATUS, RESULT_OPENED)
            .set(BID_NOTICE_RESULTS.CREATED_AT, now)
            .set(BID_NOTICE_RESULTS.UPDATED_AT, now)
            .onConflictDoNothing()
            .execute()
        return dsl
            .select(BID_NOTICE_RESULTS.ID)
            .from(BID_NOTICE_RESULTS)
            .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(bidNoticeId))
            .and(BID_NOTICE_RESULTS.BID_CLSFC_NO.eq(bidClassificationNo))
            .and(BID_NOTICE_RESULTS.RBID_NO.eq(rebidNo))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne(BID_NOTICE_RESULTS.ID)
            ?: persistenceError("reserve result를 생성하거나 잠글 수 없습니다.")
    }

    private fun replacePrices(
        bidResultId: Long,
        command: BidNoticeResultWholeSetFinalizeCommand,
        rows: List<BidNoticeResultReservePriceStagingRowsRecord>,
    ) {
        dsl
            .update(BID_NOTICE_RESULT_RESERVE_PRICES)
            .set(BID_NOTICE_RESULT_RESERVE_PRICES.DELETED_AT, command.finalizedAt)
            .set(BID_NOTICE_RESULT_RESERVE_PRICES.UPDATED_AT, command.finalizedAt)
            .where(BID_NOTICE_RESULT_RESERVE_PRICES.BID_RESULT_ID.eq(bidResultId))
            .and(BID_NOTICE_RESULT_RESERVE_PRICES.DELETED_AT.isNull)
            .execute()
        val counts =
            dsl
                .batch(
                    rows.map { row ->
                        dsl
                            .insertInto(BID_NOTICE_RESULT_RESERVE_PRICES)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.BID_RESULT_ID, bidResultId)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.SEQUENCE_NO, row.sequenceNo)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.CANDIDATE_PRICE, row.candidatePrice)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.SELECTED, row.selected)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.DRAW_COUNT, row.drawCount)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.WRITTEN_AT, row.writtenAt)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.LAST_SOURCE_PAYLOAD_ID, row.sourcePayloadId)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.LAST_TARGET_ID, command.targetId)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.SOURCE_OPERATION, command.sourceOperation.name)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.CREATED_AT, command.finalizedAt)
                            .set(BID_NOTICE_RESULT_RESERVE_PRICES.UPDATED_AT, command.finalizedAt)
                    },
                ).execute()
        if (counts.size != rows.size || counts.any { it != 1 }) persistenceError("reserve 전체 목록을 저장할 수 없습니다.")
    }

    private fun applyCommon(
        bidResultId: Long,
        row: BidNoticeResultReservePriceStagingRowsRecord,
        updatedAt: OffsetDateTime,
    ) {
        val affected =
            dsl
                .update(BID_NOTICE_RESULTS)
                .set(BID_NOTICE_RESULTS.PLANNED_PRICE, row.plannedPrice)
                .set(BID_NOTICE_RESULTS.BASE_AMOUNT, row.baseAmount)
                .set(BID_NOTICE_RESULTS.DECLARED_RESERVE_PRICE_COUNT, row.declaredReservePriceCount)
                .set(BID_NOTICE_RESULTS.WINNER_SELECTION_BASIS, row.winnerSelectionBasis)
                .set(BID_NOTICE_RESULTS.RESERVE_PRICE_OPENED_AT, row.reservePriceOpenedAt)
                .set(BID_NOTICE_RESULTS.BASE_AMOUNT_UPPER_COUNT, row.baseAmountUpperCount)
                .set(BID_NOTICE_RESULTS.PLANNED_PRICE_PURE_CONSTRUCTION_COST, row.plannedPricePureConstructionCost)
                .set(BID_NOTICE_RESULTS.UPDATED_AT, updatedAt)
                .where(BID_NOTICE_RESULTS.ID.eq(bidResultId))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .execute()
        if (affected != 1) persistenceError("reserve 공통 projection을 갱신할 수 없습니다.")
    }

    private fun rowValues(row: BidNoticeResultReservePriceStagingRowsRecord): List<Any?> =
        commonValues(row) + listOf(row.sequenceNo, row.candidatePrice, row.selected, row.drawCount, row.writtenAt)

    private fun commonValues(row: BidNoticeResultReservePriceStagingRowsRecord): List<Any?> =
        listOf(
            row.bidNoticeId,
            row.bidClsfcNo,
            row.rbidNo,
            row.plannedPrice,
            row.baseAmount,
            row.declaredReservePriceCount,
            row.winnerSelectionBasis,
            row.reservePriceOpenedAt,
            row.baseAmountUpperCount,
            row.plannedPricePureConstructionCost,
        )

    private fun combine(
        current: BidNoticeResultWholeSetFinalizeResult,
        next: BidNoticeResultWholeSetFinalizeResult,
    ): BidNoticeResultWholeSetFinalizeResult =
        when {
            current == BidNoticeResultWholeSetFinalizeResult.APPLIED || next == BidNoticeResultWholeSetFinalizeResult.APPLIED ->
                BidNoticeResultWholeSetFinalizeResult.APPLIED
            current == BidNoticeResultWholeSetFinalizeResult.SUPERSEDED || next == BidNoticeResultWholeSetFinalizeResult.SUPERSEDED ->
                BidNoticeResultWholeSetFinalizeResult.SUPERSEDED
            else -> next
        }

    private fun conflict(message: String): Nothing = throw NaraSourcePayloadJobPermanentException(message)

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val RESULT_OPENED = "OPENED"
    }
}
