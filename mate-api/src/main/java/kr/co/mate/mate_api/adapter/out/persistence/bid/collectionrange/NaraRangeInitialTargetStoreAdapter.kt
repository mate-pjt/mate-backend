package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionRunTargetInsertItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionRunTargetsInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialAObservation
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialTargetInsert
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialTargetItem
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialTargetSnapshot
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialTargetStorePort
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeInitialRequestKey
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraInitialTargetSelectionOrigin
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_INITIAL_TARGET_SNAPSHOTS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 기존 typed ledger와 초기 선택 marker를 연결한다. 호출자의 현재 owner/operation 잠금 transaction에 참여한다. */
@Repository
class NaraRangeInitialTargetStoreAdapter(
    private val dsl: DSLContext,
    private val baseTargets: BidNoticeBaseAmountCollectionRunTargetPort,
) : NaraRangeInitialTargetStorePort {
    override fun find(
        collectionRunId: Long,
        phase: String,
    ): NaraRangeInitialTargetSnapshot? {
        requirePhase(phase)
        val m = NARA_RANGE_INITIAL_TARGET_SNAPSHOTS
        val marker =
            dsl
                .selectFrom(m)
                .where(m.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(m.PHASE.eq(phase))
                .fetchOne() ?: return null
        val rows = targetRows(collectionRunId, phase, marker.selectedAt ?: invalid())
        val count = marker.selectedTargetCount ?: invalid()
        if (count != rows.size || rows.map { it.bidNoticeId }.toSet().size != count) invalid()
        return NaraRangeInitialTargetSnapshot(
            marker.selectedAt ?: invalid(),
            marker.noticeCount ?: invalid(),
            count,
            marker.blockedNoticeCount ?: invalid(),
            rows,
        )
    }

    override fun insert(
        collectionRunId: Long,
        phase: String,
        noticeCount: Int,
        blockedCount: Int,
        targets: List<NaraRangeInitialTargetInsert>,
        selectedAt: OffsetDateTime,
    ): NaraRangeInitialTargetSnapshot {
        requirePhase(phase)
        if (phase == "BID_RESULT_SUMMARY") {
            val t = BID_NOTICE_RESULT_COLLECTION_TARGETS
            targets.forEach { target ->
                if (dsl
                        .insertInto(t)
                        .set(t.COLLECTION_RUN_ID, collectionRunId)
                        .set(t.TARGET_STAGE, "SUMMARY")
                        .set(t.SOURCE_OPERATION, target.sourceOperation)
                        .set(t.BID_NOTICE_ID, target.bidNoticeId)
                        .set(t.BUSINESS_TYPE, target.businessType.name)
                        .set(t.SUMMARY_SELECTION_ORIGIN, "INITIAL")
                        .set(t.SUMMARY_SELECTED_AT, selectedAt)
                        .set(t.DIRECT_REQUEST_KEY, target.requestKey)
                        .set(t.CREATED_AT, selectedAt)
                        .set(t.UPDATED_AT, selectedAt)
                        .execute() != 1
                ) {
                    invalid()
                }
            }
        } else {
            baseTargets.insertTargets(
                BidNoticeBaseAmountCollectionRunTargetsInsertCommand(
                    collectionRunId,
                    targets.map {
                        BidNoticeBaseAmountCollectionRunTargetInsertItem(
                            it.bidNoticeId,
                            BidNoticeBaseAmountCollectionTargetType.valueOf(phase),
                            it.businessType,
                            null,
                            it.requestKey,
                            NaraInitialTargetSelectionOrigin.INITIAL,
                        )
                    },
                    selectedAt,
                ),
            )
        }
        val m = NARA_RANGE_INITIAL_TARGET_SNAPSHOTS
        if (dsl
                .insertInto(m)
                .set(m.COLLECTION_RUN_ID, collectionRunId)
                .set(m.PHASE, phase)
                .set(m.SELECTED_AT, selectedAt)
                .set(m.NOTICE_COUNT, noticeCount)
                .set(m.SELECTED_TARGET_COUNT, targets.size)
                .set(m.BLOCKED_NOTICE_COUNT, blockedCount)
                .execute() != 1
        ) {
            invalid()
        }
        return find(collectionRunId, phase) ?: invalid()
    }

    override fun aObservations(collectionRunId: Long): List<NaraRangeInitialAObservation> =
        dsl
            .fetch(
                """
                SELECT t.bid_notice_id, t.source_payload_id, t.external_failure_event_id,
                       p.id AS raw_id, p.collection_run_id AS raw_run, p.processing_job_id,
                       j.id AS job_id, j.collection_run_id AS job_run, j.collection_operation AS job_operation,
                       j.status AS job_status, a.is_applicable, a.acquisition_status
                FROM bid_notice_base_amount_collection_run_targets t
                LEFT JOIN bid_notice_base_amount_source_payloads p ON p.id = t.source_payload_id AND p.deleted_at IS NULL
                LEFT JOIN nara_source_payload_processing_jobs j ON j.id = p.processing_job_id AND j.deleted_at IS NULL
                LEFT JOIN bid_notice_a_values a ON a.bid_notice_id = t.bid_notice_id
                WHERE t.collection_run_id = ? AND t.target_type = 'BASE_AMOUNT' AND t.selection_origin = 'INITIAL'
                ORDER BY t.bid_notice_id
                """.trimIndent(),
                collectionRunId,
            ).map { row ->
                if (row.long("source_payload_id") != null &&
                    (
                        row.long("raw_id") == null ||
                            row.long("job_id") == null ||
                            row.long("raw_run") != collectionRunId ||
                            row.long("job_run") != collectionRunId ||
                            row.get("job_operation", String::class.java) != "BASE_AMOUNT"
                    )
                ) {
                    invalid()
                }
                NaraRangeInitialAObservation(
                    row.long("bid_notice_id") ?: invalid(),
                    row.get("job_status", String::class.java),
                    row.long("external_failure_event_id") != null,
                    row.get("is_applicable", Boolean::class.javaObjectType),
                    row.get("acquisition_status", String::class.java),
                )
            }

    /** 저장된 선택의 전체 대상을 공고·실행 귀속과 함께 읽어 일부 누락을 작은 정상 집합으로 숨기지 않는다. */
    private fun targetRows(
        runId: Long,
        phase: String,
        selectedAt: OffsetDateTime,
    ): List<NaraRangeInitialTargetItem> {
        val table: String
        val source: String
        val key: String
        val predicate: String
        val selectedColumn: String
        if (phase == "BID_RESULT_SUMMARY") {
            table = "bid_notice_result_collection_targets"
            source = "source_operation"
            key = "direct_request_key"
            predicate = "t.target_stage = 'SUMMARY' AND t.summary_selection_origin = 'INITIAL'"
            selectedColumn = "summary_selected_at"
        } else {
            table = "bid_notice_base_amount_collection_run_targets"
            source = "target_type"
            key = "request_key"
            predicate = "t.selection_origin = 'INITIAL' AND t.target_type = ?"
            selectedColumn = "selected_at"
        }
        // 테이블/열/조건은 위의 닫힌 phase 분기로만 고르며 외부 문자열을 SQL 식별자로 사용하지 않는다.
        val sql =
            """
            SELECT t.id, t.bid_notice_id, t.business_type, t.$source AS source_operation, t.$key AS request_key,
                   t.$selectedColumn AS selection_at,
                   n.id AS notice_id, n.deleted_at AS notice_deleted, n.bid_type,
                   n.bid_ntce_no, n.bid_ntce_ord, r.bid_ntce_no AS frozen_no, r.bid_ntce_ord AS frozen_ord
            FROM $table t
            LEFT JOIN bid_notices n ON n.id = t.bid_notice_id
            LEFT JOIN nara_collection_run_notices r
              ON r.collection_run_id = t.collection_run_id AND r.bid_notice_id = t.bid_notice_id AND r.deleted_at IS NULL
            WHERE t.collection_run_id = ? AND $predicate
            ORDER BY t.id
            """.trimIndent()
        val bindings = if (phase == "BID_RESULT_SUMMARY") arrayOf<Any>(runId) else arrayOf<Any>(runId, phase)
        return dsl.fetch(sql, *bindings).map { row ->
            if (row.long("notice_id") == null ||
                row.get("notice_deleted", OffsetDateTime::class.java) != null ||
                row.get("bid_ntce_no", String::class.java) != row.get("frozen_no", String::class.java) ||
                row.get("bid_ntce_ord", String::class.java) != row.get("frozen_ord", String::class.java) ||
                row.get("business_type", String::class.java) != row.get("bid_type", String::class.java)
            ) {
                invalid()
            }
            val noticeId = row.long("bid_notice_id") ?: invalid()
            val expectedKey =
                if (phase == "BID_RESULT_SUMMARY") {
                    NaraRangeInitialRequestKey.summary(runId, noticeId)
                } else {
                    NaraRangeInitialRequestKey.baseAmount(runId, noticeId, BidNoticeBaseAmountCollectionTargetType.valueOf(phase))
                }
            if (row.get("selection_at", OffsetDateTime::class.java)?.toInstant() != selectedAt.toInstant() ||
                row.get("request_key", String::class.java) != expectedKey
            ) {
                invalid()
            }
            NaraRangeInitialTargetItem(
                row.long("id") ?: invalid(),
                row.long("bid_notice_id") ?: invalid(),
                row.get("frozen_no", String::class.java) ?: invalid(),
                row.get("frozen_ord", String::class.java) ?: invalid(),
                BidType.entries.firstOrNull { it.name == row.get("business_type", String::class.java) } ?: invalid(),
                row.get("source_operation", String::class.java) ?: invalid(),
                row.get("request_key", String::class.java) ?: invalid(),
            )
        }
    }

    private fun Record.long(name: String): Long? = get(name, Long::class.javaObjectType)

    /** 닫힌 단계만 SQL 분기로 전달하며 외부 문자열을 테이블·열 이름으로 사용하지 않는다. */
    private fun requirePhase(phase: String) {
        if (phase !in setOf("BASE_AMOUNT", "A_VALUE", "BID_RESULT_SUMMARY")) invalid()
    }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
}
