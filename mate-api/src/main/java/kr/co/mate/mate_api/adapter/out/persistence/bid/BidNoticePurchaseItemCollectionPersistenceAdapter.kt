package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemUnresolvedTarget
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemSnapshotRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemTargetSummary
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemDirectPageCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemExternalFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemAppliedResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemExternalFailureResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemReconciliationResult
import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemRequestKey
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemApplyResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemTargetOutcome
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticePurchaseItemCollectionTargetsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticePurchaseItemSectionStatesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticePurchaseItemStagingRowsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticePurchaseItemsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Query
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.OffsetDateTime

/** 구매품목 target snapshot, 외부 실패 outcome과 whole-set reconciliation을 저장한다. */
@Repository
class BidNoticePurchaseItemCollectionPersistenceAdapter(
    private val dsl: DSLContext,
    private val clock: Clock,
) : BidNoticePurchaseItemCollectionPort {
    override fun createSnapshot(
        collectionRunId: Long,
        createdAt: OffsetDateTime,
    ): PurchaseItemSnapshotRecord {
        dsl
            .selectFrom(NARA_COLLECTION_RUNS)
            .where(NARA_COLLECTION_RUNS.ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne() ?: invalidInput("수집 실행 묶음을 찾을 수 없습니다. collectionRunId=$collectionRunId")
        val operation =
            dsl
                .selectFrom(NARA_COLLECTION_RUN_OPERATIONS)
                .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(NaraCollectionRunOperation.PURCHASE_ITEM.name))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne()
                ?: invalidInput("PURCHASE_ITEM operation이 등록되지 않았습니다.")
        ensureBidNoticeListTerminal(collectionRunId)
        val status = enumValue<NaraCollectionRunOperationStatus>(operation.status, "operation 상태")
        if (status.isTerminalStatus()) invalidInput("terminal PURCHASE_ITEM operation에는 target snapshot을 만들 수 없습니다. status=$status")

        val selected = selectCandidates(collectionRunId)
        val existing = selectTargets(collectionRunId)
        if (status == NaraCollectionRunOperationStatus.RUNNING) {
            if (operation.startedAt == null) consistencyError("RUNNING PURCHASE_ITEM operation에 snapshot 확정 시각이 없습니다.")
            verifySameSnapshot(existing, selected)
            return selected.toSnapshotRecord(collectionRunId, duplicate = true)
        }
        if (status != NaraCollectionRunOperationStatus.PENDING || operation.startedAt != null || existing.isNotEmpty()) {
            consistencyError("PURCHASE_ITEM snapshot 생성 전 상태가 올바르지 않습니다. status=$status")
        }

        val snapshotQueries =
            selected.sortedBy { it.bidNoticeId }.map { candidate ->
                dsl
                    .insertInto(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID, collectionRunId)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID, candidate.bidNoticeId)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BUSINESS_TYPE, candidate.businessType.name)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.SELECTED_SOURCE_VERSION_AT, candidate.sourceVersionAt)
                    .set(
                        BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.DIRECT_REQUEST_KEY,
                        BidNoticePurchaseItemRequestKey.seed(collectionRunId, candidate.bidNoticeId, candidate.businessType),
                    ).set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME, BidNoticePurchaseItemTargetOutcome.PENDING.name)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.CREATED_AT, createdAt)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.UPDATED_AT, createdAt)
            }
        executeExactBatch(snapshotQueries, "target snapshot insert")
        val transitioned =
            dsl
                .update(NARA_COLLECTION_RUN_OPERATIONS)
                .set(NARA_COLLECTION_RUN_OPERATIONS.STATUS, NaraCollectionRunOperationStatus.RUNNING.name)
                .set(NARA_COLLECTION_RUN_OPERATIONS.STARTED_AT, createdAt)
                .set(NARA_COLLECTION_RUN_OPERATIONS.UPDATED_AT, createdAt)
                .where(NARA_COLLECTION_RUN_OPERATIONS.ID.eq(operation.id))
                .and(NARA_COLLECTION_RUN_OPERATIONS.STATUS.eq(NaraCollectionRunOperationStatus.PENDING.name))
                .and(NARA_COLLECTION_RUN_OPERATIONS.STARTED_AT.isNull)
                .execute()
        if (transitioned != 1) consistencyError("PURCHASE_ITEM operation을 snapshot RUNNING 상태로 전환할 수 없습니다.")
        return selected.toSnapshotRecord(collectionRunId, duplicate = false)
    }

    override fun createManualTarget(
        collectionRunId: Long,
        bidNoticeId: Long,
        createdAt: OffsetDateTime,
    ): PurchaseItemTargetRecord {
        val run =
            dsl
                .selectFrom(NARA_COLLECTION_RUNS)
                .where(NARA_COLLECTION_RUNS.ID.eq(collectionRunId))
                .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne() ?: invalidInput("수동 구매품목 Run을 찾을 수 없습니다. collectionRunId=$collectionRunId")
        if (enumValue<NaraCollectionMode>(run.collectionMode, "수집 모드") != NaraCollectionMode.MANUAL_REPAIR) {
            invalidInput("MANUAL_REPAIR Run에만 수동 구매품목 target을 만들 수 있습니다.")
        }
        val operation =
            dsl
                .selectFrom(NARA_COLLECTION_RUN_OPERATIONS)
                .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(NaraCollectionRunOperation.PURCHASE_ITEM.name))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne() ?: invalidInput("수동 Run에 PURCHASE_ITEM operation이 없습니다.")
        if (enumValue<NaraCollectionRunOperationStatus>(operation.status, "operation 상태") != NaraCollectionRunOperationStatus.PENDING ||
            operation.startedAt != null
        ) {
            consistencyError("수동 PURCHASE_ITEM target 생성 전 operation 상태가 올바르지 않습니다.")
        }
        val notice =
            dsl
                .selectFrom(BID_NOTICES)
                .where(BID_NOTICES.ID.eq(bidNoticeId))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne() ?: invalidInput("수동 구매품목 대상 공고를 찾을 수 없습니다.")
        val businessType = enumValue<BidType>(notice.bidType, "업무 유형")
        if (businessType !in setOf(BidType.GOODS, BidType.SERVICE)) {
            invalidInput("물품·용역 공고만 구매품목을 수동 수집할 수 있습니다.")
        }
        val targetId =
            dsl
                .insertInto(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID, collectionRunId)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID, bidNoticeId)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BUSINESS_TYPE, businessType.name)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.SELECTED_SOURCE_VERSION_AT, notice.sourceVersionAt)
                .set(
                    BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.DIRECT_REQUEST_KEY,
                    BidNoticePurchaseItemRequestKey.seed(collectionRunId, bidNoticeId, businessType),
                ).set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME, BidNoticePurchaseItemTargetOutcome.PENDING.name)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.CREATED_AT, createdAt)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.UPDATED_AT, createdAt)
                .returning(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID)
                .fetchOne(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID)
                ?: consistencyError("수동 구매품목 target ID가 없습니다.")
        val transitioned =
            dsl
                .update(NARA_COLLECTION_RUN_OPERATIONS)
                .set(NARA_COLLECTION_RUN_OPERATIONS.STATUS, NaraCollectionRunOperationStatus.RUNNING.name)
                .set(NARA_COLLECTION_RUN_OPERATIONS.STARTED_AT, createdAt)
                .set(NARA_COLLECTION_RUN_OPERATIONS.UPDATED_AT, createdAt)
                .where(NARA_COLLECTION_RUN_OPERATIONS.ID.eq(operation.id))
                .and(NARA_COLLECTION_RUN_OPERATIONS.STATUS.eq(NaraCollectionRunOperationStatus.PENDING.name))
                .execute()
        if (transitioned != 1) consistencyError("수동 PURCHASE_ITEM operation을 RUNNING으로 전환할 수 없습니다.")
        return findTargetForUpdate(targetId) ?: consistencyError("생성한 수동 구매품목 target을 조회할 수 없습니다.")
    }

    override fun findTargetForUpdate(targetId: Long): PurchaseItemTargetRecord? =
        dsl
            .select(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.asterisk(), BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .from(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID))
            .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.eq(targetId))
            .forUpdate()
            .fetchOne()
            ?.toTarget()

    override fun findTargets(
        collectionRunId: Long,
        businessType: BidType,
    ): List<PurchaseItemTargetRecord> =
        dsl
            .select(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.asterisk(), BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .from(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID))
            .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BUSINESS_TYPE.eq(businessType.name))
            .orderBy(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID)
            .fetch { it.toTarget() }

    override fun acceptDirectPage(command: PurchaseItemDirectPageCommand): PurchaseItemTargetRecord {
        val target = findTargetForUpdate(command.targetId) ?: invalidInput("구매품목 단건 target을 찾을 수 없습니다.")
        if (target.collectionRunId != command.collectionRunId || target.businessType != command.businessType) {
            conflict("단건 원문의 Run 또는 업무 유형이 target과 일치하지 않습니다.")
        }
        if (target.outcome == BidNoticePurchaseItemTargetOutcome.EXTERNAL_FAILED) {
            conflict("외부 실패로 확정된 target에는 원문 페이지를 접수할 수 없습니다.")
        }
        val expectedRequestKey = BidNoticePurchaseItemRequestKey.page(target.directRequestKey, command.pageNo)
        if (command.requestKey != expectedRequestKey) invalidInput("단건 원문 requestKey가 directRequestKey와 pageNo에서 파생된 값이 아닙니다.")
        if (command.pageNo !in 1..command.targetPageCount) invalidInput("pageNo가 targetPageCount 범위를 벗어났습니다.")
        val existingExpected = target.expectedDirectPayloadCount
        if (existingExpected != null && existingExpected != command.targetPageCount) {
            conflict("같은 target의 targetPageCount가 최초 접수 값과 일치하지 않습니다.")
        }
        if (existingExpected == null) {
            dsl
                .update(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.EXPECTED_DIRECT_PAYLOAD_COUNT, command.targetPageCount)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.UPDATED_AT, command.acceptedAt)
                .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.eq(command.targetId))
                .execute()
        }
        return target.copy(expectedDirectPayloadCount = command.targetPageCount)
    }

    override fun reportExternalFailure(command: PurchaseItemExternalFailureCommand): PurchaseItemExternalFailureResult {
        val target = findTargetForUpdate(command.targetId) ?: invalidInput("구매품목 target을 찾을 수 없습니다.")
        if (target.collectionRunId != command.collectionRunId || target.directRequestKey != command.directRequestKey) {
            conflict("target과 collectionRunId 또는 directRequestKey가 일치하지 않습니다.")
        }
        if (target.outcome == BidNoticePurchaseItemTargetOutcome.SOURCE_RECEIVED) {
            conflict("원문 수신으로 확정된 target을 외부 실패로 변경할 수 없습니다.")
        }
        val existing =
            dsl
                .selectFrom(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS)
                .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS.TARGET_ID.eq(command.targetId))
                .fetchOne()
        if (existing != null) {
            if (existing.directRequestKey != command.directRequestKey ||
                existing.errorCode != command.errorCode ||
                existing.errorMessage != command.errorMessage
            ) {
                consistencyError("기존 외부 실패 보고와 논리 요청이 일치하지 않습니다.")
            }
            return PurchaseItemExternalFailureResult(command.targetId, duplicate = true)
        }
        val eventId =
            dsl
                .insertInto(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS.TARGET_ID, command.targetId)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS.DIRECT_REQUEST_KEY, command.directRequestKey)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS.ERROR_CODE, command.errorCode)
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS.ERROR_MESSAGE, command.errorMessage.take(1000))
                .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS.FAILED_AT, command.failedAt)
                .returning(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS.ID)
                .fetchOne()
                ?.id
                ?: consistencyError("구매품목 외부 실패 event를 저장할 수 없습니다.")
        dsl
            .update(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
            .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME, BidNoticePurchaseItemTargetOutcome.EXTERNAL_FAILED.name)
            .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.EXTERNAL_FAILURE_EVENT_ID, eventId)
            .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.RESOLVED_AT, command.failedAt)
            .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.UPDATED_AT, command.failedAt)
            .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.eq(command.targetId))
            .execute()
        return PurchaseItemExternalFailureResult(command.targetId, duplicate = false)
    }

    override fun findSummary(
        collectionRunId: Long,
        lock: Boolean,
    ): PurchaseItemTargetSummary {
        if (lock) {
            dsl
                .select(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID)
                .from(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
                .orderBy(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID)
                .forUpdate()
                .fetch()
        }
        val selected = DSL.count()
        val received =
            DSL.count().filterWhere(
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME.eq(BidNoticePurchaseItemTargetOutcome.SOURCE_RECEIVED.name),
            )
        val failed =
            DSL.count().filterWhere(
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME.eq(BidNoticePurchaseItemTargetOutcome.EXTERNAL_FAILED.name),
            )
        val pending =
            DSL.count().filterWhere(
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME.eq(BidNoticePurchaseItemTargetOutcome.PENDING.name),
            )
        val skipped =
            DSL.count().filterWhere(
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME.eq(BidNoticePurchaseItemTargetOutcome.NOTICE_DELETED.name),
            )
        val row =
            dsl
                .select(selected, received, failed, skipped, pending)
                .from(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
                .fetchOne()!!
        return PurchaseItemTargetSummary(
            row[selected].toLong(),
            row[received].toLong(),
            row[failed].toLong(),
            row[skipped].toLong(),
            row[pending].toLong(),
        )
    }

    override fun terminalizeDeletedTargets(
        collectionRunId: Long,
        resolvedAt: OffsetDateTime,
    ): Int {
        val unappliedTargets =
            dsl
                .select(
                    BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID,
                    BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID,
                ).from(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.APPLY_RESULT.isNull)
                .and(
                    BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME.`in`(
                        BidNoticePurchaseItemTargetOutcome.PENDING.name,
                        BidNoticePurchaseItemTargetOutcome.SOURCE_RECEIVED.name,
                        BidNoticePurchaseItemTargetOutcome.EXTERNAL_FAILED.name,
                    ),
                ).orderBy(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID)
                .forUpdate()
                .fetch()
        if (unappliedTargets.isEmpty()) return 0

        val noticeIds =
            unappliedTargets
                .map { required(it[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID], "target 공고 ID가 없습니다.") }
                .distinct()
                .sorted()
        val deletedNoticeIds =
            dsl
                .select(BID_NOTICES.ID, BID_NOTICES.DELETED_AT)
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.`in`(noticeIds))
                .orderBy(BID_NOTICES.ID)
                .forUpdate()
                .fetch()
                .filter { it[BID_NOTICES.DELETED_AT] != null }
                .mapTo(mutableSetOf()) { required(it[BID_NOTICES.ID], "공고 ID가 없습니다.") }
        if (deletedNoticeIds.isEmpty()) return 0

        val deletedTargetIds =
            unappliedTargets
                .filter {
                    required(it[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID], "target 공고 ID가 없습니다.") in
                        deletedNoticeIds
                }.map { required(it[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID], "target ID가 없습니다.") }
        return dsl
            .update(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
            .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME, BidNoticePurchaseItemTargetOutcome.NOTICE_DELETED.name)
            .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.APPLY_RESULT, BidNoticePurchaseItemApplyResult.SKIPPED.name)
            .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.RESOLVED_AT, resolvedAt)
            .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.UPDATED_AT, resolvedAt)
            .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.`in`(deletedTargetIds))
            .and(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.APPLY_RESULT.isNull)
            .and(
                BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME.`in`(
                    BidNoticePurchaseItemTargetOutcome.PENDING.name,
                    BidNoticePurchaseItemTargetOutcome.SOURCE_RECEIVED.name,
                    BidNoticePurchaseItemTargetOutcome.EXTERNAL_FAILED.name,
                ),
            ).execute()
    }

    @Transactional
    override fun findUnresolved(
        collectionRunId: Long,
        limit: Int,
    ): List<BidNoticePurchaseItemUnresolvedTarget> {
        terminalizeDeletedTargets(collectionRunId, OffsetDateTime.now(clock))
        return dsl
            .select(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.asterisk(), BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .from(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID))
            .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME.eq(BidNoticePurchaseItemTargetOutcome.PENDING.name))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID)
            .limit(limit)
            .fetch { row ->
                BidNoticePurchaseItemUnresolvedTarget(
                    targetId = required(row[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID], "target ID가 없습니다."),
                    bidNoticeId = required(row[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID], "공고 ID가 없습니다."),
                    bidNtceNo = required(row[BID_NOTICES.BID_NTCE_NO], "공고번호가 없습니다."),
                    bidNtceOrd = required(row[BID_NOTICES.BID_NTCE_ORD], "공고차수가 없습니다."),
                    businessType = enumValue(row[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BUSINESS_TYPE], "업무 유형"),
                    directRequestKey =
                        required(
                            row[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.DIRECT_REQUEST_KEY],
                            "directRequestKey가 없습니다.",
                        ),
                )
            }
    }

    override fun reconcile(
        collectionRunId: Long,
        completedAt: OffsetDateTime,
    ): PurchaseItemReconciliationResult {
        val targets =
            dsl
                .selectFrom(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
                .orderBy(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID)
                .forUpdate()
                .fetch()
        val targetIds = targets.map { required(it.id, "target ID가 없습니다.") }
        val noticeIds = targets.mapNotNull { it.bidNoticeId }.distinct().sorted()
        if (noticeIds.isNotEmpty()) {
            dsl
                .select(BID_NOTICES.ID)
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.`in`(noticeIds))
                .orderBy(BID_NOTICES.ID)
                .forUpdate()
                .fetch()
        }

        val linkedPayloadCounts = findLinkedPayloadCounts(targetIds)
        val jobStatuses = findTargetJobStatuses(targetIds)
        val openFailureTargetIds = findOpenFailureTargetIds(targetIds)
        val stagingByTarget = findStagingByTarget(targetIds)
        val sectionStatesByNotice = findSectionStatesByNotice(noticeIds)
        val activeItemsByNotice = findActiveItemsByNotice(noticeIds)

        val sectionWrites = mutableListOf<SectionStateWrite>()
        val itemWrites = mutableListOf<ItemWrite>()
        val applyWrites = mutableListOf<ApplyResultWrite>()
        var skipped = 0
        var missing = 0
        targets.forEach { target ->
            val targetId = required(target.id, "target ID가 없습니다.")
            val bidNoticeId = required(target.bidNoticeId, "target 공고 ID가 없습니다.")
            if (target.outcome == BidNoticePurchaseItemTargetOutcome.NOTICE_DELETED.name) {
                if (target.applyResult != BidNoticePurchaseItemApplyResult.SKIPPED.name) {
                    consistencyError("삭제 공고 target의 적용 결과가 SKIPPED가 아닙니다. targetId=$targetId")
                }
                skipped++
                return@forEach
            }
            if (target.outcome == BidNoticePurchaseItemTargetOutcome.PENDING.name) {
                missing++
                return@forEach
            }
            validateTargetPayloadCompletion(target, linkedPayloadCounts[targetId] ?: 0, jobStatuses[targetId].orEmpty())
            val state = sectionStatesByNotice[bidNoticeId]
            if (!isNewer(target, state?.appliedSourceVersionAt, state?.appliedTargetId)) {
                applyWrites += ApplyResultWrite(targetId, BidNoticePurchaseItemApplyResult.SUPERSEDED)
                return@forEach
            }
            val hasFailure =
                target.outcome != BidNoticePurchaseItemTargetOutcome.SOURCE_RECEIVED.name ||
                    targetId in openFailureTargetIds
            if (hasFailure) {
                sectionWrites +=
                    SectionStateWrite(
                        target,
                        BidNoticeEnrichmentStatus.FETCH_FAILED,
                        "PURCHASE_ITEM_COLLECTION_FAILED",
                        "구매품목 수집 또는 원문 항목 처리에 실패했습니다.",
                        state?.lastSuccessfulCollectedAt,
                    )
                applyWrites += ApplyResultWrite(targetId, BidNoticePurchaseItemApplyResult.FAILED_RETAINED)
                return@forEach
            }
            val canonical = canonicalRows(stagingByTarget[targetId].orEmpty())
            itemWrites += planItemWrites(bidNoticeId, targetId, canonical, activeItemsByNotice[bidNoticeId].orEmpty())
            sectionWrites +=
                SectionStateWrite(
                    target,
                    if (canonical.isEmpty()) BidNoticeEnrichmentStatus.NO_ROWS else BidNoticeEnrichmentStatus.HAS_ROWS,
                    null,
                    null,
                    completedAt,
                )
            applyWrites += ApplyResultWrite(targetId, BidNoticePurchaseItemApplyResult.APPLIED)
        }
        val applied = applyWrites.count { it.result == BidNoticePurchaseItemApplyResult.APPLIED }
        val superseded = applyWrites.count { it.result == BidNoticePurchaseItemApplyResult.SUPERSEDED }
        val failedRetained = applyWrites.count { it.result == BidNoticePurchaseItemApplyResult.FAILED_RETAINED }
        if (targets.size != applied + superseded + failedRetained + skipped + missing) {
            consistencyError(
                "구매품목 reconcile target 집계가 일치하지 않습니다. " +
                    "selected=${targets.size}, applied=$applied, superseded=$superseded, " +
                    "failed=$failedRetained, skipped=$skipped, missing=$missing",
            )
        }
        if (missing != 0) consistencyError("구매품목 reconcile에 미도착 target이 있습니다. missing=$missing")

        executeSectionWrites(sectionWrites, completedAt)
        executeItemWrites(itemWrites, completedAt)
        executeApplyWrites(applyWrites, completedAt)
        return PurchaseItemReconciliationResult(targets.size, applied, superseded, failedRetained)
    }

    override fun findAppliedResult(targetId: Long): PurchaseItemAppliedResult {
        val target =
            dsl
                .selectFrom(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.eq(targetId))
                .fetchOne() ?: invalidInput("구매품목 target을 찾을 수 없습니다. targetId=$targetId")
        val sectionStatus =
            dsl
                .select(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.STATUS)
                .from(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES)
                .where(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_TARGET_ID.eq(targetId))
                .fetchOne(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.STATUS)
                ?.let { enumValue<BidNoticeEnrichmentStatus>(it, "구매품목 section 상태") }
        val externalFailure =
            target.externalFailureEventId?.let { failureId ->
                dsl
                    .selectFrom(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS)
                    .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_FAILURE_EVENTS.ID.eq(failureId))
                    .fetchOne()
            }
        return PurchaseItemAppliedResult(
            enumValue(target.applyResult, "구매품목 적용 결과"),
            sectionStatus,
            externalFailure?.errorCode,
            externalFailure?.errorMessage,
        )
    }

    private fun ensureBidNoticeListTerminal(collectionRunId: Long) {
        val value =
            dsl
                .select(NARA_COLLECTION_RUN_OPERATIONS.STATUS)
                .from(NARA_COLLECTION_RUN_OPERATIONS)
                .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(NaraCollectionRunOperation.BID_NOTICE_LIST.name))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
                .fetchOne(NARA_COLLECTION_RUN_OPERATIONS.STATUS)
                ?: invalidInput("BID_NOTICE_LIST operation을 찾을 수 없습니다.")
        val status = enumValue<NaraCollectionRunOperationStatus>(value, "BID_NOTICE_LIST 상태")
        if (!status.isTerminalStatus() ||
            status in
            setOf(
                NaraCollectionRunOperationStatus.FAILED,
                NaraCollectionRunOperationStatus.SKIPPED,
                NaraCollectionRunOperationStatus.ABORTED,
            )
        ) {
            invalidInput("BID_NOTICE_LIST가 성공 terminal 상태가 아닙니다. status=$status")
        }
    }

    private fun selectCandidates(collectionRunId: Long): List<SnapshotCandidate> =
        dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE, BID_NOTICES.SOURCE_VERSION_AT)
            .from(NARA_COLLECTION_RUN_NOTICES)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID))
            .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICES.BID_TYPE.`in`(BidType.GOODS.name, BidType.SERVICE.name))
            .orderBy(BID_NOTICES.ID)
            .fetch { row ->
                SnapshotCandidate(
                    required(row[BID_NOTICES.ID], "공고 ID가 없습니다."),
                    enumValue(row[BID_NOTICES.BID_TYPE], "업무 유형"),
                    row[BID_NOTICES.SOURCE_VERSION_AT],
                )
            }

    private fun selectTargets(collectionRunId: Long) =
        dsl
            .selectFrom(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
            .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
            .orderBy(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID)
            .fetch()

    private fun verifySameSnapshot(
        existing: List<BidNoticePurchaseItemCollectionTargetsRecord>,
        selected: List<SnapshotCandidate>,
    ) {
        val left = existing.map { Triple(it.bidNoticeId, it.businessType, it.selectedSourceVersionAt?.toInstant()) }
        val right = selected.map { Triple(it.bidNoticeId, it.businessType.name, it.sourceVersionAt?.toInstant()) }
        if (left != right) consistencyError("기존 PURCHASE_ITEM snapshot과 현재 Run 공고 집합이 일치하지 않습니다.")
    }

    private fun List<SnapshotCandidate>.toSnapshotRecord(
        collectionRunId: Long,
        duplicate: Boolean,
    ) = PurchaseItemSnapshotRecord(
        collectionRunId,
        count { it.businessType == BidType.GOODS },
        count { it.businessType == BidType.SERVICE },
        duplicate,
    )

    private fun Record.toTarget(): PurchaseItemTargetRecord =
        PurchaseItemTargetRecord(
            id = required(this[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID], "target ID가 없습니다."),
            collectionRunId = required(this[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID], "Run ID가 없습니다."),
            bidNoticeId = required(this[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID], "공고 ID가 없습니다."),
            bidNtceNo = required(this[BID_NOTICES.BID_NTCE_NO], "공고번호가 없습니다."),
            bidNtceOrd = required(this[BID_NOTICES.BID_NTCE_ORD], "공고차수가 없습니다."),
            businessType = enumValue(this[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BUSINESS_TYPE], "업무 유형"),
            directRequestKey = required(this[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.DIRECT_REQUEST_KEY], "directRequestKey가 없습니다."),
            outcome = enumValue(this[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME], "target outcome"),
            expectedDirectPayloadCount = this[BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.EXPECTED_DIRECT_PAYLOAD_COUNT],
        )

    private fun isNewer(
        target: BidNoticePurchaseItemCollectionTargetsRecord,
        currentVersion: OffsetDateTime?,
        currentTargetId: Long?,
    ): Boolean {
        if (currentTargetId == null) return true
        val incoming = target.selectedSourceVersionAt
        return when {
            incoming != null && currentVersion == null -> true
            incoming == null && currentVersion != null -> false
            incoming != null &&
                currentVersion != null &&
                !incoming.toInstant().equals(
                    currentVersion.toInstant(),
                ) -> incoming.isAfter(currentVersion)
            else -> required(target.id, "target ID가 없습니다.") >= currentTargetId
        }
    }

    private fun canonicalRows(rows: List<BidNoticePurchaseItemStagingRowsRecord>): List<BidNoticePurchaseItemStagingRowsRecord> =
        rows
            .groupBy { required(it.bidClsfcNo, "staging 분류번호가 없습니다.") to required(it.productSequenceNo, "staging 순번이 없습니다.") }
            .map { (key, values) ->
                val first = values.first()
                if (values.any { !sameValues(first, it) }) consistencyError("같은 구매품목 source key의 정규화 값이 서로 다릅니다. key=$key")
                values.maxBy { required(it.sourcePayloadId, "staging 원문 ID가 없습니다.") }
            }.sortedWith(compareBy({ it.bidClsfcNo }, { it.productSequenceNo }))

    private fun sameValues(
        a: BidNoticePurchaseItemStagingRowsRecord,
        b: BidNoticePurchaseItemStagingRowsRecord,
    ): Boolean =
        a.itemClassificationNo == b.itemClassificationNo &&
            a.itemClassificationName == b.itemClassificationName &&
            a.detailedItemNo == b.detailedItemNo &&
            a.detailedItemName == b.detailedItemName &&
            a.specification == b.specification &&
            sameNumber(a.quantity, b.quantity) &&
            a.unit == b.unit &&
            sameNumber(a.unitPrice, b.unitPrice) &&
            a.deliveryDeadline == b.deliveryDeadline &&
            a.deliveryDays == b.deliveryDays &&
            a.deliveryPlace == b.deliveryPlace &&
            a.deliveryCondition == b.deliveryCondition

    private fun sameNumber(
        a: BigDecimal?,
        b: BigDecimal?,
    ): Boolean =
        when {
            a == null || b == null -> a == null && b == null
            else -> a.compareTo(b) == 0
        }

    private fun findLinkedPayloadCounts(targetIds: List<Long>): Map<Long, Int> {
        if (targetIds.isEmpty()) return emptyMap()
        val count = DSL.count()
        return dsl
            .select(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID, count)
            .from(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS)
            .where(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID.`in`(targetIds))
            .groupBy(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID)
            .fetch()
            .associate {
                required(it[BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID], "target ID가 없습니다.") to
                    required(it[count], "payload count가 없습니다.")
            }
    }

    private fun findTargetJobStatuses(targetIds: List<Long>): Map<Long, List<String>> {
        if (targetIds.isEmpty()) return emptyMap()
        return dsl
            .select(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID, NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS)
            .from(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS)
            .join(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS)
            .on(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.SOURCE_PAYLOAD_ID))
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .where(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID.`in`(targetIds))
            .orderBy(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID, BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.ID)
            .fetch()
            .groupBy(
                { required(it[BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID], "target ID가 없습니다.") },
                { required(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "Job 상태가 없습니다.") },
            )
    }

    private fun findOpenFailureTargetIds(targetIds: List<Long>): Set<Long> {
        if (targetIds.isEmpty()) return emptySet()
        return dsl
            .select(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.COLLECTION_TARGET_ID)
            .from(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES)
            .where(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.COLLECTION_TARGET_ID.`in`(targetIds))
            .and(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.RESOLUTION_STATUS.eq("OPEN"))
            .fetchSet(BID_NOTICE_PURCHASE_ITEM_SOURCE_FAILURES.COLLECTION_TARGET_ID)
            .filterNotNull()
            .toSet()
    }

    private fun findStagingByTarget(targetIds: List<Long>): Map<Long, List<BidNoticePurchaseItemStagingRowsRecord>> {
        if (targetIds.isEmpty()) return emptyMap()
        return dsl
            .selectFrom(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS)
            .where(BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.TARGET_ID.`in`(targetIds))
            .orderBy(
                BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.TARGET_ID,
                BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.BID_CLSFC_NO,
                BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.PRODUCT_SEQUENCE_NO,
                BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.SOURCE_PAYLOAD_ID,
                BID_NOTICE_PURCHASE_ITEM_STAGING_ROWS.SOURCE_ITEM_INDEX,
            ).fetch()
            .groupBy { required(it.targetId, "staging target ID가 없습니다.") }
    }

    private fun findSectionStatesByNotice(noticeIds: List<Long>): Map<Long, BidNoticePurchaseItemSectionStatesRecord> {
        if (noticeIds.isEmpty()) return emptyMap()
        return dsl
            .selectFrom(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES)
            .where(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID.`in`(noticeIds))
            .fetch()
            .associateBy { required(it.bidNoticeId, "section 공고 ID가 없습니다.") }
    }

    private fun findActiveItemsByNotice(noticeIds: List<Long>): Map<Long, List<BidNoticePurchaseItemsRecord>> {
        if (noticeIds.isEmpty()) return emptyMap()
        return dsl
            .selectFrom(BID_NOTICE_PURCHASE_ITEMS)
            .where(BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID.`in`(noticeIds))
            .and(BID_NOTICE_PURCHASE_ITEMS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID,
                BID_NOTICE_PURCHASE_ITEMS.BID_CLSFC_NO,
                BID_NOTICE_PURCHASE_ITEMS.PRODUCT_SEQUENCE_NO,
                BID_NOTICE_PURCHASE_ITEMS.ID,
            ).fetch()
            .groupBy { required(it.bidNoticeId, "item 공고 ID가 없습니다.") }
    }

    private fun validateTargetPayloadCompletion(
        target: BidNoticePurchaseItemCollectionTargetsRecord,
        linkedPayloadCount: Int,
        jobStatuses: List<String>,
    ) {
        if (target.outcome != BidNoticePurchaseItemTargetOutcome.SOURCE_RECEIVED.name) return
        val targetId = required(target.id, "target ID가 없습니다.")
        if (linkedPayloadCount == 0 || linkedPayloadCount != jobStatuses.size) {
            consistencyError(
                "SOURCE_RECEIVED target의 payload/Job 수가 일치하지 않습니다. " +
                    "targetId=$targetId, payloads=$linkedPayloadCount, jobs=${jobStatuses.size}",
            )
        }
        target.expectedDirectPayloadCount?.let { expected ->
            if (linkedPayloadCount != expected) {
                consistencyError("단건 target page 수가 일치하지 않습니다. targetId=$targetId, expected=$expected, actual=$linkedPayloadCount")
            }
        }
        val terminalStatuses = setOf(NaraSourcePayloadJobStatus.PROCESSED.name, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name)
        if (jobStatuses.any { it !in terminalStatuses }) {
            consistencyError("SOURCE_RECEIVED target에 미완료 Job이 있습니다. targetId=$targetId, statuses=$jobStatuses")
        }
    }

    private fun planItemWrites(
        bidNoticeId: Long,
        targetId: Long,
        rows: List<BidNoticePurchaseItemStagingRowsRecord>,
        active: List<BidNoticePurchaseItemsRecord>,
    ): List<ItemWrite> {
        val desiredKeys = rows.map { it.bidClsfcNo to it.productSequenceNo }.toSet()
        val activeByKey = active.associateBy { it.bidClsfcNo to it.productSequenceNo }
        val deletes = active.filter { (it.bidClsfcNo to it.productSequenceNo) !in desiredKeys }.map { ItemWrite.Delete(it) }
        val upserts =
            rows.map { row ->
                activeByKey[row.bidClsfcNo to row.productSequenceNo]
                    ?.let { ItemWrite.Update(it, row, targetId) }
                    ?: ItemWrite.Insert(bidNoticeId, row, targetId)
            }
        return deletes + upserts
    }

    private fun executeSectionWrites(
        writes: List<SectionStateWrite>,
        at: OffsetDateTime,
    ) {
        val queries =
            writes.sortedBy { required(it.target.bidNoticeId, "section 공고 ID가 없습니다.") }.map { write ->
                sectionStateQuery(write, at)
            }
        executeExactBatch(queries, "section state")
    }

    private fun sectionStateQuery(
        write: SectionStateWrite,
        at: OffsetDateTime,
    ): Query =
        dsl
            .insertInto(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID, write.target.bidNoticeId)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.STATUS, write.status.name)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_SOURCE_VERSION_AT, write.target.selectedSourceVersionAt)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_TARGET_ID, write.target.id)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.LAST_SUCCESSFUL_COLLECTED_AT, write.successfulAt)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.LAST_ATTEMPTED_AT, at)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.COLLECTION_RUN_ID, write.target.collectionRunId)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.ERROR_CODE, write.errorCode)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.ERROR_MESSAGE, write.errorMessage)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.CREATED_AT, at)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.UPDATED_AT, at)
            .onConflict(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID)
            .doUpdate()
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.STATUS, write.status.name)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_SOURCE_VERSION_AT, write.target.selectedSourceVersionAt)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_TARGET_ID, write.target.id)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.LAST_SUCCESSFUL_COLLECTED_AT, write.successfulAt)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.LAST_ATTEMPTED_AT, at)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.COLLECTION_RUN_ID, write.target.collectionRunId)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.ERROR_CODE, write.errorCode)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.ERROR_MESSAGE, write.errorMessage)
            .set(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.UPDATED_AT, at)

    private fun executeItemWrites(
        writes: List<ItemWrite>,
        at: OffsetDateTime,
    ) {
        val deletes = writes.filterIsInstance<ItemWrite.Delete>().sortedBy { required(it.item.id, "item ID가 없습니다.") }
        val updates =
            writes.filterIsInstance<ItemWrite.Update>().sortedWith(
                compareBy({
                    it.item.bidNoticeId
                }, { it.row.bidClsfcNo }, { it.row.productSequenceNo }),
            )
        val inserts =
            writes.filterIsInstance<ItemWrite.Insert>().sortedWith(
                compareBy({
                    it.bidNoticeId
                }, { it.row.bidClsfcNo }, { it.row.productSequenceNo }),
            )
        executeExactBatch(
            deletes.map {
                dsl
                    .update(BID_NOTICE_PURCHASE_ITEMS)
                    .set(BID_NOTICE_PURCHASE_ITEMS.DELETED_AT, at)
                    .set(BID_NOTICE_PURCHASE_ITEMS.UPDATED_AT, at)
                    .where(BID_NOTICE_PURCHASE_ITEMS.ID.eq(it.item.id))
                    .and(BID_NOTICE_PURCHASE_ITEMS.DELETED_AT.isNull)
            },
            "current item soft-delete",
        )
        executeExactBatch(updates.map { itemUpdateQuery(it, at) }, "current item update")
        executeExactBatch(inserts.map { itemInsertQuery(it, at) }, "current item insert")
    }

    private fun itemUpdateQuery(
        write: ItemWrite.Update,
        at: OffsetDateTime,
    ): Query =
        dsl
            .update(BID_NOTICE_PURCHASE_ITEMS)
            .set(BID_NOTICE_PURCHASE_ITEMS.ITEM_CLASSIFICATION_NO, write.row.itemClassificationNo)
            .set(BID_NOTICE_PURCHASE_ITEMS.ITEM_CLASSIFICATION_NAME, write.row.itemClassificationName)
            .set(BID_NOTICE_PURCHASE_ITEMS.DETAILED_ITEM_NO, write.row.detailedItemNo)
            .set(BID_NOTICE_PURCHASE_ITEMS.DETAILED_ITEM_NAME, write.row.detailedItemName)
            .set(BID_NOTICE_PURCHASE_ITEMS.SPECIFICATION, write.row.specification)
            .set(BID_NOTICE_PURCHASE_ITEMS.QUANTITY, write.row.quantity)
            .set(BID_NOTICE_PURCHASE_ITEMS.UNIT, write.row.unit)
            .set(BID_NOTICE_PURCHASE_ITEMS.UNIT_PRICE, write.row.unitPrice)
            .set(BID_NOTICE_PURCHASE_ITEMS.DELIVERY_DEADLINE, write.row.deliveryDeadline)
            .set(BID_NOTICE_PURCHASE_ITEMS.DELIVERY_DAYS, write.row.deliveryDays)
            .set(BID_NOTICE_PURCHASE_ITEMS.DELIVERY_PLACE, write.row.deliveryPlace)
            .set(BID_NOTICE_PURCHASE_ITEMS.DELIVERY_CONDITION, write.row.deliveryCondition)
            .set(BID_NOTICE_PURCHASE_ITEMS.LAST_SOURCE_PAYLOAD_ID, write.row.sourcePayloadId)
            .set(BID_NOTICE_PURCHASE_ITEMS.LAST_TARGET_ID, write.targetId)
            .set(BID_NOTICE_PURCHASE_ITEMS.UPDATED_AT, at)
            .where(BID_NOTICE_PURCHASE_ITEMS.ID.eq(write.item.id))
            .and(BID_NOTICE_PURCHASE_ITEMS.DELETED_AT.isNull)

    private fun itemInsertQuery(
        write: ItemWrite.Insert,
        at: OffsetDateTime,
    ): Query =
        dsl
            .insertInto(BID_NOTICE_PURCHASE_ITEMS)
            .set(BID_NOTICE_PURCHASE_ITEMS.BID_NOTICE_ID, write.bidNoticeId)
            .set(BID_NOTICE_PURCHASE_ITEMS.BID_CLSFC_NO, write.row.bidClsfcNo)
            .set(BID_NOTICE_PURCHASE_ITEMS.PRODUCT_SEQUENCE_NO, write.row.productSequenceNo)
            .set(BID_NOTICE_PURCHASE_ITEMS.CREATED_AT, at)
            .set(BID_NOTICE_PURCHASE_ITEMS.ITEM_CLASSIFICATION_NO, write.row.itemClassificationNo)
            .set(BID_NOTICE_PURCHASE_ITEMS.ITEM_CLASSIFICATION_NAME, write.row.itemClassificationName)
            .set(BID_NOTICE_PURCHASE_ITEMS.DETAILED_ITEM_NO, write.row.detailedItemNo)
            .set(BID_NOTICE_PURCHASE_ITEMS.DETAILED_ITEM_NAME, write.row.detailedItemName)
            .set(BID_NOTICE_PURCHASE_ITEMS.SPECIFICATION, write.row.specification)
            .set(BID_NOTICE_PURCHASE_ITEMS.QUANTITY, write.row.quantity)
            .set(BID_NOTICE_PURCHASE_ITEMS.UNIT, write.row.unit)
            .set(BID_NOTICE_PURCHASE_ITEMS.UNIT_PRICE, write.row.unitPrice)
            .set(BID_NOTICE_PURCHASE_ITEMS.DELIVERY_DEADLINE, write.row.deliveryDeadline)
            .set(BID_NOTICE_PURCHASE_ITEMS.DELIVERY_DAYS, write.row.deliveryDays)
            .set(BID_NOTICE_PURCHASE_ITEMS.DELIVERY_PLACE, write.row.deliveryPlace)
            .set(BID_NOTICE_PURCHASE_ITEMS.DELIVERY_CONDITION, write.row.deliveryCondition)
            .set(BID_NOTICE_PURCHASE_ITEMS.LAST_SOURCE_PAYLOAD_ID, write.row.sourcePayloadId)
            .set(BID_NOTICE_PURCHASE_ITEMS.LAST_TARGET_ID, write.targetId)
            .set(BID_NOTICE_PURCHASE_ITEMS.UPDATED_AT, at)

    private fun executeApplyWrites(
        writes: List<ApplyResultWrite>,
        at: OffsetDateTime,
    ) {
        val queries =
            writes.sortedBy { it.targetId }.map { write ->
                dsl
                    .update(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.APPLY_RESULT, write.result.name)
                    .set(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.UPDATED_AT, at)
                    .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.eq(write.targetId))
                    .and(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.APPLY_RESULT.isNull)
            }
        executeExactBatch(queries, "target apply-result")
    }

    private fun executeExactBatch(
        queries: List<Query>,
        label: String,
    ) {
        if (queries.isEmpty()) return
        val counts = dsl.batch(queries).execute()
        if (counts.size != queries.size || counts.any { it != 1 }) {
            consistencyError("$label batch affected-row가 일치하지 않습니다. counts=${counts.contentToString()}")
        }
    }

    private data class SectionStateWrite(
        val target: BidNoticePurchaseItemCollectionTargetsRecord,
        val status: BidNoticeEnrichmentStatus,
        val errorCode: String?,
        val errorMessage: String?,
        val successfulAt: OffsetDateTime?,
    )

    private data class ApplyResultWrite(
        val targetId: Long,
        val result: BidNoticePurchaseItemApplyResult,
    )

    private sealed interface ItemWrite {
        data class Delete(
            val item: BidNoticePurchaseItemsRecord,
        ) : ItemWrite

        data class Update(
            val item: BidNoticePurchaseItemsRecord,
            val row: BidNoticePurchaseItemStagingRowsRecord,
            val targetId: Long,
        ) : ItemWrite

        data class Insert(
            val bidNoticeId: Long,
            val row: BidNoticePurchaseItemStagingRowsRecord,
            val targetId: Long,
        ) : ItemWrite
    }

    private data class SnapshotCandidate(
        val bidNoticeId: Long,
        val businessType: BidType,
        val sourceVersionAt: OffsetDateTime?,
    )

    private fun NaraCollectionRunOperationStatus.isTerminalStatus(): Boolean =
        this in
            setOf(
                NaraCollectionRunOperationStatus.COMPLETED,
                NaraCollectionRunOperationStatus.PARTIALLY_FAILED,
                NaraCollectionRunOperationStatus.FAILED,
                NaraCollectionRunOperationStatus.SKIPPED,
                NaraCollectionRunOperationStatus.ABORTED,
            )

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        label: String,
    ): T =
        try {
            enumValueOf(required(value, "$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            consistencyError("지원하지 않는 $label 값입니다. value=$value")
        }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: consistencyError(message)

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
