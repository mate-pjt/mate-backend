package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentValue
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeAValueComponentDefinitionResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTargetObservation
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentFreshnessDecision
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentFreshnessPolicy
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentVersion
import kr.co.mate.mate_api.domain.bid.service.BidNoticeBaseAmountRecheckPolicy
import kr.co.mate.mate_api.domain.bid.service.BidNoticeBaseAmountRecheckSchedule
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeAValuesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountSourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.logging.AppLog
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL.row
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.OffsetDateTime

/**
 * 기초금액 원문, 현재 기초금액/A 상태, component와 item 실패를 PostgreSQL에 저장한다.
 */
@Repository
class BidNoticeBaseAmountSourcePayloadPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountSourcePayloadPort {
    private val jsonMapper = JsonMapper.builder().build()

    override fun insert(command: BidNoticeBaseAmountSourcePayloadInsertCommand): BidNoticeBaseAmountSourcePayloadResult =
        dsl
            .insertInto(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID, command.processingJobId)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_RUN_ID, command.collectionRunId)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_OPERATION, command.collectionOperation.name)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.SOURCE_OPERATION, command.sourceOperation.name)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_SCOPE, command.requestScope.name)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_KEY, command.requestKey)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_PARAMS, JSONB.valueOf(command.requestParams.toJsonbString()))
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.TARGET_BID_NOTICE_ID, command.targetBidNoticeId)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUESTED_BID_NTCE_NO, command.requestedBidNtceNo)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUESTED_BID_NTCE_ORD, command.requestedBidNtceOrd)
            .set(
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID,
                command.manualCollectionRequestId,
            ).set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PAYLOAD_JSON, JSONB.valueOf(command.payloadJson.toJsonbString()))
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT, command.fetchedAt)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.CREATED_AT, command.savedAt)
            .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.UPDATED_AT, command.savedAt)
            .returning()
            .fetchOne()
            ?.toResult()
            ?: persistenceError("기초금액 원문 JSON을 저장할 수 없습니다. requestKey=${command.requestKey}")

    override fun findByProcessingJobId(processingJobId: Long): BidNoticeBaseAmountSourcePayloadResult? =
        dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID.eq(processingJobId))
            .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne()
            ?.toResult()

    override fun findComponentDefinitions(): List<BidNoticeAValueComponentDefinitionResult> =
        dsl
            .selectFrom(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
            .where(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.REVIEW_STATUS.eq(REVIEW_APPROVED))
            .fetch { record ->
                BidNoticeAValueComponentDefinitionResult(
                    id = required(record.id, "A 구성항목 정의 ID가 없습니다."),
                    sourceAmountField = required(record.sourceAmountField, "A 구성항목 원문 필드가 없습니다."),
                    inclusionMode = required(record.inclusionMode, "A 구성항목 포함 방식이 없습니다."),
                    sourceFlagField = record.sourceFlagField,
                    effectiveFrom = record.effectiveFrom,
                    effectiveTo = record.effectiveTo,
                )
            }

    override fun normalize(command: BidNoticeBaseAmountNormalizeCommand): BidNoticeBaseAmountNormalizeResult {
        val notices = findNotices(command.items)
        val targetNotice = findTargetNotice(command)
        val failures = command.failures.toMutableList()
        var succeeded = 0
        var excluded = command.excludedItemCount

        lockStateRows((notices.values.map { it.id } + listOfNotNull(targetNotice?.id)).distinct())
        saveCandidates(command)
        command.items.sortedBy { it.itemIndex }.forEach { item ->
            val notice = notices[item.bidNtceNo to item.bidNtceOrd]
            if (notice == null) {
                failures += item.failure("NOTICE_NOT_FOUND", null, "기초금액을 저장할 활성 공고를 찾을 수 없습니다.")
                return@forEach
            }
            if (command.targetBidNoticeId != null && notice.id != command.targetBidNoticeId) {
                failures += item.failure("TARGET_NOTICE_MISMATCH", null, "단건 요청 target 공고 ID와 응답 공고가 일치하지 않습니다.")
                return@forEach
            }

            val baseRecord = lockBaseAmount(notice.id)
            val aValueRecord = lockAValue(notice.id)
            val decision = decide(command, item, baseRecord, aValueRecord)
            when (decision) {
                NormalizeDecision.EXCLUDED -> excluded += 1
                is NormalizeDecision.Failed -> failures += item.failure(decision.errorCode, decision.errorField, decision.message)
                NormalizeDecision.APPLY -> {
                    applyBaseAmount(command.sourcePayloadId, item.baseAmountSnapshot, baseRecord, command.normalizedAt)
                    applyAValue(
                        command.sourcePayloadId,
                        command.sourceOperation,
                        item.itemIndex,
                        item.aValueSnapshot,
                        aValueRecord,
                        command.normalizedAt,
                    )
                    updateSuccessfulCheckLifecycle(command, notice)
                    succeeded += 1
                }
            }
        }
        if (
            command.requestScope == BidNoticeBaseAmountRequestScope.BID_NOTICE &&
            succeeded == 0 &&
            failures.isEmpty() &&
            excluded == command.itemCount
        ) {
            updateTargetZeroLifecycle(command, required(targetNotice, "단건 재확인 대상 공고를 찾을 수 없습니다."))
        }

        saveFailures(command, failures)
        return BidNoticeBaseAmountNormalizeResult(
            sourcePayloadId = command.sourcePayloadId,
            itemCount = command.itemCount,
            succeededItemCount = succeeded,
            failedItemCount = failures.size,
            excludedItemCount = excluded,
            targetObservation =
                targetObservation(
                    command = command,
                    succeededItemCount = succeeded,
                    failedItemCount = failures.size,
                    excludedItemCount = excluded,
                ),
        )
    }

    private fun targetObservation(
        command: BidNoticeBaseAmountNormalizeCommand,
        succeededItemCount: Int,
        failedItemCount: Int,
        excludedItemCount: Int,
    ): BidNoticeBaseAmountTargetObservation =
        when {
            command.requestScope == BidNoticeBaseAmountRequestScope.WINDOW ->
                BidNoticeBaseAmountTargetObservation.NOT_APPLICABLE

            succeededItemCount > 0 ->
                BidNoticeBaseAmountTargetObservation.SUCCESS

            failedItemCount == 0 && excludedItemCount == command.itemCount ->
                BidNoticeBaseAmountTargetObservation.NO_DATA

            else ->
                BidNoticeBaseAmountTargetObservation.FAILURE
        }

    private fun findNotices(items: List<BidNoticeBaseAmountNormalizeItem>): Map<Pair<String, String>, NoticeMatch> {
        if (items.isEmpty()) return emptyMap()
        val keys = items.map { row(it.bidNtceNo, it.bidNtceOrd) }.distinct()
        return dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD, BID_NOTICES.BID_END_DATE)
            .from(BID_NOTICES)
            .where(row(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD).`in`(keys))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetch { record ->
                val key =
                    required(record[BID_NOTICES.BID_NTCE_NO], "저장된 공고번호가 없습니다.") to
                        required(record[BID_NOTICES.BID_NTCE_ORD], "저장된 공고차수가 없습니다.")
                key to
                    NoticeMatch(
                        id = required(record[BID_NOTICES.ID], "저장된 공고 ID가 없습니다."),
                        bidNtceNo = key.first,
                        bidNtceOrd = key.second,
                        bidEndDate = record[BID_NOTICES.BID_END_DATE],
                    )
            }.toMap()
    }

    private fun findTargetNotice(command: BidNoticeBaseAmountNormalizeCommand): NoticeMatch? {
        val targetId = command.targetBidNoticeId ?: return null
        val record =
            dsl
                .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD, BID_NOTICES.BID_END_DATE)
                .from(BID_NOTICES)
                .where(BID_NOTICES.ID.eq(targetId))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .fetchOne()
                ?: return null
        val notice =
            NoticeMatch(
                id = required(record[BID_NOTICES.ID], "단건 재확인 대상 공고 ID가 없습니다."),
                bidNtceNo = required(record[BID_NOTICES.BID_NTCE_NO], "단건 재확인 대상 공고번호가 없습니다."),
                bidNtceOrd = required(record[BID_NOTICES.BID_NTCE_ORD], "단건 재확인 대상 공고차수가 없습니다."),
                bidEndDate = record[BID_NOTICES.BID_END_DATE],
            )
        if (notice.bidNtceNo != command.requestedBidNtceNo || notice.bidNtceOrd != command.requestedBidNtceOrd) {
            persistenceError("단건 재확인 대상 ID와 요청 공고번호·차수가 일치하지 않습니다. bidNoticeId=$targetId")
        }
        return notice
    }

    private fun lockStateRows(noticeIds: Collection<Long>) {
        val orderedIds = noticeIds.distinct().sorted()
        if (orderedIds.isEmpty()) return

        dsl
            .select(BID_NOTICE_BASE_AMOUNTS.ID)
            .from(BID_NOTICE_BASE_AMOUNTS)
            .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.`in`(orderedIds))
            .orderBy(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID)
            .forUpdate()
            .fetch()
        dsl
            .select(BID_NOTICE_A_VALUES.ID)
            .from(BID_NOTICE_A_VALUES)
            .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.`in`(orderedIds))
            .orderBy(BID_NOTICE_A_VALUES.BID_NOTICE_ID)
            .forUpdate()
            .fetch()
    }

    private fun lockBaseAmount(bidNoticeId: Long): BidNoticeBaseAmountsRecord =
        dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNTS)
            .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(bidNoticeId))
            .forUpdate()
            .fetchOne()
            ?: persistenceError("공고 기초금액 기본 상태가 없습니다. bidNoticeId=$bidNoticeId")

    private fun lockAValue(bidNoticeId: Long): BidNoticeAValuesRecord =
        dsl
            .selectFrom(BID_NOTICE_A_VALUES)
            .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(bidNoticeId))
            .forUpdate()
            .fetchOne()
            ?: persistenceError("공고 A 기본 상태가 없습니다. bidNoticeId=$bidNoticeId")

    private fun decide(
        command: BidNoticeBaseAmountNormalizeCommand,
        item: BidNoticeBaseAmountNormalizeItem,
        baseRecord: BidNoticeBaseAmountsRecord,
        aValueRecord: BidNoticeAValuesRecord,
    ): NormalizeDecision {
        val baseConflict =
            item.baseAmountSnapshot?.let { snapshot ->
                baseRecord.sourceInputAt.sameInstant(snapshot.sourceInputAt) && !baseRecord.matches(snapshot)
            } ?: false
        if (baseConflict) {
            return NormalizeDecision.Failed("BASE_AMOUNT_SOURCE_TIME_CONFLICT", "inptDt", "같은 기초금액 입력시각의 공식 값이 서로 다릅니다.")
        }

        val aSnapshot = item.aValueSnapshot ?: return NormalizeDecision.APPLY
        if (command.sourceOperation == BidNoticeBaseAmountSourceOperation.A_VALUE) {
            when (aValueRecord.acquisitionStatus) {
                BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE.name -> return NormalizeDecision.EXCLUDED
                BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT.name ->
                    return NormalizeDecision.Failed(
                        "A_VALUE_BEFORE_BASE_AMOUNT",
                        null,
                        "기초금액 확인 전에 A 전용 복구 결과를 적용할 수 없습니다.",
                    )

                BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN.name ->
                    return NormalizeDecision.Failed(
                        "A_VALUE_APPLICABILITY_UNKNOWN",
                        null,
                        "A 적용 여부를 확인하기 전에 A 전용 복구 결과를 적용할 수 없습니다.",
                    )

                BidNoticeAValueAcquisitionStatus.RECHECK_EXHAUSTED.name ->
                    if (aValueRecord.isApplicable != true) {
                        return NormalizeDecision.Failed(
                            "A_VALUE_NOT_APPLICABLE",
                            null,
                            "A 적용 공고가 아닌 종료 상태에는 A 전용 결과를 적용할 수 없습니다.",
                        )
                    }
            }
        }

        val existingAt =
            if (command.sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) {
                aValueRecord.lastBaseAmountSourceAt
            } else {
                aValueRecord.lastAValueFetchedAt
            }
        val existingFingerprint =
            if (command.sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) {
                aValueRecord.lastBaseAmountSourceFingerprint
            } else {
                aValueRecord.lastAValueSourceFingerprint
            }
        val resolvesUnknownApplicability =
            aValueRecord.acquisitionStatus == BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN.name &&
                aSnapshot.isApplicable != null
        if (
            existingAt.sameInstant(aSnapshot.sourceAt) &&
            existingFingerprint != null &&
            existingFingerprint != aSnapshot.fingerprint &&
            !resolvesUnknownApplicability
        ) {
            return NormalizeDecision.Failed(
                "A_VALUE_SOURCE_TIME_CONFLICT",
                null,
                "같은 A 정보 출처와 시각의 공식 값이 서로 다릅니다.",
            )
        }
        val componentConflict =
            aSnapshot.components.any { component ->
                componentFreshnessDecision(
                    aValueId = required(aValueRecord.id, "공고 A 상태 ID가 없습니다."),
                    component = component,
                    sourceOperation = command.sourceOperation,
                    sourceAt = aSnapshot.sourceAt,
                ) == BidNoticeAValueComponentFreshnessDecision.CONFLICT
            }
        if (componentConflict) {
            return NormalizeDecision.Failed(
                "A_VALUE_COMPONENT_SOURCE_TIME_CONFLICT",
                null,
                "같은 A 구성항목 출처와 시각의 공식 값이 서로 다릅니다.",
            )
        }
        return NormalizeDecision.APPLY
    }

    private fun applyBaseAmount(
        sourcePayloadId: Long,
        snapshot: BidNoticeBaseAmountSnapshot?,
        record: BidNoticeBaseAmountsRecord,
        savedAt: OffsetDateTime,
    ) {
        snapshot ?: return
        val currentAt = record.sourceInputAt
        if (currentAt != null && !snapshot.sourceInputAt.isAfter(currentAt)) return

        dsl
            .update(BID_NOTICE_BASE_AMOUNTS)
            .set(BID_NOTICE_BASE_AMOUNTS.PUBLICATION_STATUS, BidNoticeBaseAmountPublicationStatus.PUBLISHED.name)
            .set(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT, snapshot.baseAmount)
            .set(BID_NOTICE_BASE_AMOUNTS.EVALUATION_BASE_AMOUNT, snapshot.evaluationBaseAmount)
            .set(BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST, snapshot.pureConstructionCost)
            .set(BID_NOTICE_BASE_AMOUNTS.AVAILABLE_AMOUNT, snapshot.availableAmount)
            .set(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT_OPENED_AT, snapshot.baseAmountOpenedAt)
            .set(BID_NOTICE_BASE_AMOUNTS.SOURCE_INPUT_AT, snapshot.sourceInputAt)
            .set(BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_BEGIN_RATE, snapshot.reservePriceRangeBeginRate)
            .set(BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_END_RATE, snapshot.reservePriceRangeEndRate)
            .set(BID_NOTICE_BASE_AMOUNTS.DIFFICULTY_COEFFICIENT, snapshot.difficultyCoefficient)
            .set(BID_NOTICE_BASE_AMOUNTS.OTHER_GENERAL_EXPENSE_BASE_RATE, snapshot.otherGeneralExpenseBaseRate)
            .set(BID_NOTICE_BASE_AMOUNTS.GENERAL_MANAGEMENT_BASE_RATE, snapshot.generalManagementBaseRate)
            .set(BID_NOTICE_BASE_AMOUNTS.PROFIT_BASE_RATE, snapshot.profitBaseRate)
            .set(BID_NOTICE_BASE_AMOUNTS.LABOR_COST_BASE_RATE, snapshot.laborCostBaseRate)
            .set(BID_NOTICE_BASE_AMOUNTS.ENVIRONMENT_CONSERVATION_COST, snapshot.environmentConservationCost)
            .set(BID_NOTICE_BASE_AMOUNTS.SUBCONTRACT_PAYMENT_GUARANTEE_FEE, snapshot.subcontractPaymentGuaranteeFee)
            .set(BID_NOTICE_BASE_AMOUNTS.REMARK1, snapshot.remark1)
            .set(BID_NOTICE_BASE_AMOUNTS.REMARK2, snapshot.remark2)
            .set(BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO, "0")
            .set(BID_NOTICE_BASE_AMOUNTS.RECHECK_ENDED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_BASE_AMOUNTS.RECHECK_END_REASON, null as String?)
            .set(BID_NOTICE_BASE_AMOUNTS.LAST_SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_BASE_AMOUNTS.UPDATED_AT, savedAt)
            .where(BID_NOTICE_BASE_AMOUNTS.ID.eq(record.id))
            .execute()
    }

    private fun applyAValue(
        sourcePayloadId: Long,
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        sourceItemIndex: Int,
        snapshot: BidNoticeAValueSnapshot?,
        record: BidNoticeAValuesRecord,
        savedAt: OffsetDateTime,
    ) {
        snapshot ?: return
        if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT && snapshot.isApplicable == null) {
            applyUnknownAApplicability(sourcePayloadId, snapshot, record, savedAt)
            return
        }
        val aValueId = required(record.id, "공고 A 상태 ID가 없습니다.")
        val currentAt =
            if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) {
                record.lastBaseAmountSourceAt
            } else {
                record.lastAValueFetchedAt
            }
        val resolvesUnknownApplicability =
            record.acquisitionStatus == BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN.name &&
                snapshot.isApplicable != null
        if (currentAt != null && snapshot.sourceAt.isBefore(currentAt)) return
        if (currentAt.sameInstant(snapshot.sourceAt) && !resolvesUnknownApplicability) return

        if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT && snapshot.isApplicable == false) {
            dsl.deleteFrom(BID_NOTICE_A_VALUE_COMPONENTS).where(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID.eq(aValueId)).execute()
            dsl
                .update(BID_NOTICE_A_VALUES)
                .set(BID_NOTICE_A_VALUES.ACQUISITION_STATUS, BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE.name)
                .set(BID_NOTICE_A_VALUES.IS_APPLICABLE, false)
                .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_AT, snapshot.sourceAt)
                .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_FINGERPRINT, snapshot.fingerprint)
                .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_PAYLOAD_ID, sourcePayloadId)
                .set(BID_NOTICE_A_VALUES.LAST_SOURCE_PAYLOAD_ID, sourcePayloadId)
                .set(BID_NOTICE_A_VALUES.UPDATED_AT, savedAt)
                .where(BID_NOTICE_A_VALUES.ID.eq(aValueId))
                .execute()
            return
        }

        snapshot.components.forEach { component ->
            val decision = componentFreshnessDecision(aValueId, component, sourceOperation, snapshot.sourceAt)
            if (decision == BidNoticeAValueComponentFreshnessDecision.APPLY) {
                upsertComponent(
                    aValueId = aValueId,
                    component = component,
                    sourcePayloadId = sourcePayloadId,
                    sourceOperation = sourceOperation,
                    sourceAt = snapshot.sourceAt,
                    sourceItemIndex = sourceItemIndex,
                    savedAt = savedAt,
                )
            }
        }
        val componentCount =
            if (snapshot.expectedDefinitionIds.isEmpty()) {
                0
            } else {
                dsl
                    .selectCount()
                    .from(BID_NOTICE_A_VALUE_COMPONENTS)
                    .where(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID.eq(aValueId))
                    .and(BID_NOTICE_A_VALUE_COMPONENTS.COMPONENT_DEFINITION_ID.`in`(snapshot.expectedDefinitionIds))
                    .fetchOne(0, Int::class.java) ?: 0
            }
        val wasPublished = record.acquisitionStatus == BidNoticeAValueAcquisitionStatus.PUBLISHED.name
        val status =
            if (snapshot.isComplete && componentCount >= snapshot.expectedDefinitionIds.size || wasPublished) {
                BidNoticeAValueAcquisitionStatus.PUBLISHED
            } else {
                BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED
            }
        val update =
            dsl
                .update(BID_NOTICE_A_VALUES)
                .set(BID_NOTICE_A_VALUES.ACQUISITION_STATUS, status.name)
                .set(BID_NOTICE_A_VALUES.IS_APPLICABLE, true)
                .set(BID_NOTICE_A_VALUES.LAST_SOURCE_PAYLOAD_ID, sourcePayloadId)
                .set(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_A_VALUES.RECHECK_END_REASON, null as String?)
                .set(BID_NOTICE_A_VALUES.UPDATED_AT, savedAt)

        if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) {
            update
                .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_AT, snapshot.sourceAt)
                .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_FINGERPRINT, snapshot.fingerprint)
                .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_PAYLOAD_ID, sourcePayloadId)
        } else {
            update
                .set(BID_NOTICE_A_VALUES.LAST_A_VALUE_FETCHED_AT, snapshot.sourceAt)
                .set(BID_NOTICE_A_VALUES.LAST_A_VALUE_SOURCE_FINGERPRINT, snapshot.fingerprint)
                .set(BID_NOTICE_A_VALUES.LAST_A_VALUE_SOURCE_PAYLOAD_ID, sourcePayloadId)
                .set(BID_NOTICE_A_VALUES.A_VALUE_OPENED_AT, snapshot.openedAt)
        }
        update.where(BID_NOTICE_A_VALUES.ID.eq(aValueId)).execute()
    }

    private fun applyUnknownAApplicability(
        sourcePayloadId: Long,
        snapshot: BidNoticeAValueSnapshot,
        record: BidNoticeAValuesRecord,
        savedAt: OffsetDateTime,
    ) {
        val currentAt = record.lastBaseAmountSourceAt
        if (currentAt != null && !snapshot.sourceAt.isAfter(currentAt)) return
        val status =
            record.acquisitionStatus.toEnum<BidNoticeAValueAcquisitionStatus>(
                "A 획득 상태가 올바르지 않습니다. bidNoticeId=${record.bidNoticeId}",
            )
        val canBecomeUnknown =
            status == BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT ||
                status == BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN ||
                (status == BidNoticeAValueAcquisitionStatus.RECHECK_EXHAUSTED && record.isApplicable == null)
        if (!canBecomeUnknown) return

        dsl
            .update(BID_NOTICE_A_VALUES)
            .set(BID_NOTICE_A_VALUES.ACQUISITION_STATUS, BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN.name)
            .set(BID_NOTICE_A_VALUES.IS_APPLICABLE, null as Boolean?)
            .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_AT, snapshot.sourceAt)
            .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_FINGERPRINT, snapshot.fingerprint)
            .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_A_VALUES.LAST_SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_A_VALUES.RECHECK_END_REASON, null as String?)
            .set(BID_NOTICE_A_VALUES.UPDATED_AT, savedAt)
            .where(BID_NOTICE_A_VALUES.ID.eq(record.id))
            .execute()
    }

    private fun updateSuccessfulCheckLifecycle(
        command: BidNoticeBaseAmountNormalizeCommand,
        notice: NoticeMatch,
    ) {
        when (command.sourceOperation) {
            BidNoticeBaseAmountSourceOperation.BASE_AMOUNT -> {
                updateBaseAmountLifecycle(notice, command.checkedAt, command.normalizedAt)
                updateAValueLifecycle(notice, command.checkedAt, command.normalizedAt)
            }

            BidNoticeBaseAmountSourceOperation.A_VALUE ->
                updateAValueLifecycle(notice, command.checkedAt, command.normalizedAt)
        }
    }

    private fun updateTargetZeroLifecycle(
        command: BidNoticeBaseAmountNormalizeCommand,
        notice: NoticeMatch,
    ) {
        when (command.sourceOperation) {
            BidNoticeBaseAmountSourceOperation.BASE_AMOUNT -> {
                updateBaseAmountLifecycle(notice, command.checkedAt, command.normalizedAt)
                updateAValueLifecycle(notice, command.checkedAt, command.normalizedAt)
            }

            BidNoticeBaseAmountSourceOperation.A_VALUE ->
                updateAValueLifecycle(notice, command.checkedAt, command.normalizedAt)
        }
    }

    private fun updateBaseAmountLifecycle(
        notice: NoticeMatch,
        checkedAt: OffsetDateTime,
        updatedAt: OffsetDateTime,
    ) {
        val record = lockBaseAmount(notice.id)
        val status =
            record.publicationStatus.toEnum<BidNoticeBaseAmountPublicationStatus>(
                "기초금액 공개 상태가 올바르지 않습니다. bidNoticeId=${notice.id}",
            )
        if (status == BidNoticeBaseAmountPublicationStatus.PUBLISHED) {
            dsl
                .update(BID_NOTICE_BASE_AMOUNTS)
                .set(BID_NOTICE_BASE_AMOUNTS.LAST_CHECKED_AT, laterOf(record.lastCheckedAt, checkedAt))
                .set(BID_NOTICE_BASE_AMOUNTS.NEXT_CHECK_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_BASE_AMOUNTS.RECHECK_ENDED_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_BASE_AMOUNTS.RECHECK_END_REASON, null as String?)
                .set(BID_NOTICE_BASE_AMOUNTS.UPDATED_AT, updatedAt)
                .where(BID_NOTICE_BASE_AMOUNTS.ID.eq(record.id))
                .execute()
            return
        }
        if (
            status == BidNoticeBaseAmountPublicationStatus.RECHECK_EXHAUSTED ||
            !checkedAt.isStrictlyAfter(record.lastCheckedAt)
        ) {
            return
        }
        val bidEndDate = notice.bidEndDate ?: return
        when (val schedule = BidNoticeBaseAmountRecheckPolicy.nextSchedule(checkedAt, bidEndDate)) {
            is BidNoticeBaseAmountRecheckSchedule.Next ->
                dsl
                    .update(BID_NOTICE_BASE_AMOUNTS)
                    .set(BID_NOTICE_BASE_AMOUNTS.LAST_CHECKED_AT, checkedAt)
                    .set(BID_NOTICE_BASE_AMOUNTS.NEXT_CHECK_AT, schedule.nextCheckAt)
                    .set(BID_NOTICE_BASE_AMOUNTS.RECHECK_ENDED_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_BASE_AMOUNTS.RECHECK_END_REASON, null as String?)
                    .set(BID_NOTICE_BASE_AMOUNTS.UPDATED_AT, updatedAt)
                    .where(BID_NOTICE_BASE_AMOUNTS.ID.eq(record.id))
                    .execute()

            BidNoticeBaseAmountRecheckSchedule.Exhausted -> {
                dsl
                    .update(BID_NOTICE_BASE_AMOUNTS)
                    .set(BID_NOTICE_BASE_AMOUNTS.PUBLICATION_STATUS, BidNoticeBaseAmountPublicationStatus.RECHECK_EXHAUSTED.name)
                    .set(BID_NOTICE_BASE_AMOUNTS.LAST_CHECKED_AT, checkedAt)
                    .set(BID_NOTICE_BASE_AMOUNTS.NEXT_CHECK_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_BASE_AMOUNTS.RECHECK_ENDED_AT, checkedAt)
                    .set(BID_NOTICE_BASE_AMOUNTS.RECHECK_END_REASON, EXHAUSTED_REASON)
                    .set(BID_NOTICE_BASE_AMOUNTS.UPDATED_AT, updatedAt)
                    .where(BID_NOTICE_BASE_AMOUNTS.ID.eq(record.id))
                    .execute()
                exhaustWaitingAValue(notice.id, checkedAt, updatedAt)
            }
        }
    }

    private fun updateAValueLifecycle(
        notice: NoticeMatch,
        checkedAt: OffsetDateTime,
        updatedAt: OffsetDateTime,
    ) {
        val record = lockAValue(notice.id)
        val status =
            record.acquisitionStatus.toEnum<BidNoticeAValueAcquisitionStatus>(
                "A 획득 상태가 올바르지 않습니다. bidNoticeId=${notice.id}",
            )
        if (
            status == BidNoticeAValueAcquisitionStatus.PUBLISHED ||
            status == BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE
        ) {
            dsl
                .update(BID_NOTICE_A_VALUES)
                .set(BID_NOTICE_A_VALUES.LAST_CHECKED_AT, laterOf(record.lastCheckedAt, checkedAt))
                .set(BID_NOTICE_A_VALUES.NEXT_CHECK_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_A_VALUES.RECHECK_END_REASON, null as String?)
                .set(BID_NOTICE_A_VALUES.UPDATED_AT, updatedAt)
                .where(BID_NOTICE_A_VALUES.ID.eq(record.id))
                .execute()
            return
        }
        val recheckableStatuses =
            setOf(
                BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN,
                BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED,
            )
        if (
            status !in recheckableStatuses ||
            !checkedAt.isStrictlyAfter(record.lastCheckedAt)
        ) {
            return
        }
        val bidEndDate = notice.bidEndDate ?: return
        when (val schedule = BidNoticeBaseAmountRecheckPolicy.nextSchedule(checkedAt, bidEndDate)) {
            is BidNoticeBaseAmountRecheckSchedule.Next ->
                dsl
                    .update(BID_NOTICE_A_VALUES)
                    .set(BID_NOTICE_A_VALUES.LAST_CHECKED_AT, checkedAt)
                    .set(BID_NOTICE_A_VALUES.NEXT_CHECK_AT, schedule.nextCheckAt)
                    .set(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_A_VALUES.RECHECK_END_REASON, null as String?)
                    .set(BID_NOTICE_A_VALUES.UPDATED_AT, updatedAt)
                    .where(BID_NOTICE_A_VALUES.ID.eq(record.id))
                    .execute()

            BidNoticeBaseAmountRecheckSchedule.Exhausted ->
                dsl
                    .update(BID_NOTICE_A_VALUES)
                    .set(BID_NOTICE_A_VALUES.ACQUISITION_STATUS, BidNoticeAValueAcquisitionStatus.RECHECK_EXHAUSTED.name)
                    .set(BID_NOTICE_A_VALUES.LAST_CHECKED_AT, checkedAt)
                    .set(BID_NOTICE_A_VALUES.NEXT_CHECK_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT, checkedAt)
                    .set(BID_NOTICE_A_VALUES.RECHECK_END_REASON, EXHAUSTED_REASON)
                    .set(BID_NOTICE_A_VALUES.UPDATED_AT, updatedAt)
                    .where(BID_NOTICE_A_VALUES.ID.eq(record.id))
                    .execute()
        }
    }

    private fun exhaustWaitingAValue(
        bidNoticeId: Long,
        checkedAt: OffsetDateTime,
        updatedAt: OffsetDateTime,
    ) {
        dsl
            .update(BID_NOTICE_A_VALUES)
            .set(BID_NOTICE_A_VALUES.ACQUISITION_STATUS, BidNoticeAValueAcquisitionStatus.RECHECK_EXHAUSTED.name)
            .set(BID_NOTICE_A_VALUES.LAST_CHECKED_AT, checkedAt)
            .set(BID_NOTICE_A_VALUES.NEXT_CHECK_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT, checkedAt)
            .set(BID_NOTICE_A_VALUES.RECHECK_END_REASON, EXHAUSTED_REASON)
            .set(BID_NOTICE_A_VALUES.UPDATED_AT, updatedAt)
            .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(bidNoticeId))
            .and(BID_NOTICE_A_VALUES.ACQUISITION_STATUS.eq(BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT.name))
            .execute()
    }

    private fun laterOf(
        current: OffsetDateTime?,
        candidate: OffsetDateTime,
    ): OffsetDateTime = if (candidate.isStrictlyAfter(current)) candidate else required(current, "기존 확인 시각이 없습니다.")

    private fun OffsetDateTime.isStrictlyAfter(other: OffsetDateTime?): Boolean = other == null || isAfter(other)

    private fun componentFreshnessDecision(
        aValueId: Long,
        component: BidNoticeAValueComponentValue,
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        sourceAt: OffsetDateTime,
    ): BidNoticeAValueComponentFreshnessDecision {
        val existing =
            dsl
                .selectFrom(BID_NOTICE_A_VALUE_COMPONENTS)
                .where(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID.eq(aValueId))
                .and(BID_NOTICE_A_VALUE_COMPONENTS.COMPONENT_DEFINITION_ID.eq(component.definitionId))
                .forUpdate()
                .fetchOne()
                ?.let {
                    BidNoticeAValueComponentVersion(
                        sourceOperation =
                            required(it.sourceOperation, "A 구성항목 출처가 없습니다.")
                                .toEnum("A 구성항목 출처가 올바르지 않습니다."),
                        sourceAt = required(it.sourceAt, "A 구성항목 출처 시각이 없습니다."),
                        amount = it.amount,
                        included = required(it.included, "A 구성항목 포함 여부가 없습니다."),
                        sourceFlagValue = it.sourceFlagValue,
                    )
                }
        return BidNoticeAValueComponentFreshnessPolicy.decide(
            existing = existing,
            incoming =
                BidNoticeAValueComponentVersion(
                    sourceOperation = sourceOperation,
                    sourceAt = sourceAt,
                    amount = component.amount,
                    included = component.included,
                    sourceFlagValue = component.sourceFlagValue,
                ),
        )
    }

    private fun upsertComponent(
        aValueId: Long,
        component: BidNoticeAValueComponentValue,
        sourcePayloadId: Long,
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        sourceAt: OffsetDateTime,
        sourceItemIndex: Int,
        savedAt: OffsetDateTime,
    ) {
        dsl
            .insertInto(BID_NOTICE_A_VALUE_COMPONENTS)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID, aValueId)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.COMPONENT_DEFINITION_ID, component.definitionId)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.AMOUNT, component.amount)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.INCLUDED, component.included)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_FLAG_VALUE, component.sourceFlagValue)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_OPERATION, sourceOperation.name)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_AT, sourceAt)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_ITEM_INDEX, sourceItemIndex)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.CREATED_AT, savedAt)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.UPDATED_AT, savedAt)
            .onConflict(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID, BID_NOTICE_A_VALUE_COMPONENTS.COMPONENT_DEFINITION_ID)
            .doUpdate()
            .set(BID_NOTICE_A_VALUE_COMPONENTS.AMOUNT, component.amount)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.INCLUDED, component.included)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_FLAG_VALUE, component.sourceFlagValue)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_OPERATION, sourceOperation.name)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_AT, sourceAt)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_ITEM_INDEX, sourceItemIndex)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.UPDATED_AT, savedAt)
            .execute()
    }

    private fun saveCandidates(command: BidNoticeBaseAmountNormalizeCommand) {
        command.candidates.forEach { candidate ->
            val inserted =
                dsl
                    .insertInto(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.SOURCE_AMOUNT_FIELD, candidate.sourceAmountField)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.REVIEW_STATUS, REVIEW_NEEDED)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.FIRST_SEEN_AT, candidate.firstSeenAt)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.FIRST_DETECTED_SOURCE_OPERATION, command.sourceOperation.name)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.FIRST_DETECTED_SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.FIRST_DETECTED_ITEM_INDEX, candidate.itemIndex)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.CREATED_AT, command.normalizedAt)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.UPDATED_AT, command.normalizedAt)
                    .onConflict(
                        BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.SOURCE_AMOUNT_FIELD,
                        BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.EFFECTIVE_FROM,
                    ).doNothing()
                    .execute()
            if (inserted > 0) {
                AppLog.warn(
                    log,
                    "A_VALUE_COMPONENT_DEFINITION_REVIEW_NEEDED",
                    "검토가 필요한 새 A 구성항목 후보를 발견했습니다. " +
                        "sourcePayloadId=${command.sourcePayloadId}, sourceOperation=${command.sourceOperation}, " +
                        "itemIndex=${candidate.itemIndex}, sourceAmountField=${candidate.sourceAmountField}",
                )
            }
        }
    }

    private fun saveFailures(
        command: BidNoticeBaseAmountNormalizeCommand,
        failures: List<BidNoticeBaseAmountNormalizeFailure>,
    ) {
        failures.forEach { failure ->
            dsl
                .insertInto(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ITEM_INDEX, failure.itemIndex)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.BID_NTCE_NO, failure.bidNtceNo)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.BID_NTCE_ORD, failure.bidNtceOrd)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.TARGET_BID_NOTICE_ID, command.targetBidNoticeId)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_CODE, failure.errorCode)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_FIELD, failure.errorField)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_MESSAGE, failure.errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(failure.rawItemJson.toJsonbString()))
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RESOLVED_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.CREATED_AT, command.normalizedAt)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.UPDATED_AT, command.normalizedAt)
                .onConflict(
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.SOURCE_PAYLOAD_ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ITEM_INDEX,
                ).doUpdate()
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_CODE, failure.errorCode)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_FIELD, failure.errorField)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_MESSAGE, failure.errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(failure.rawItemJson.toJsonbString()))
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RESOLVED_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.UPDATED_AT, command.normalizedAt)
                .execute()
        }
    }

    private fun BidNoticeBaseAmountsRecord.matches(snapshot: BidNoticeBaseAmountSnapshot): Boolean =
        baseAmount == snapshot.baseAmount &&
            evaluationBaseAmount == snapshot.evaluationBaseAmount &&
            pureConstructionCost == snapshot.pureConstructionCost &&
            availableAmount == snapshot.availableAmount &&
            baseAmountOpenedAt.sameInstant(snapshot.baseAmountOpenedAt) &&
            reservePriceRangeBeginRate.sameNumber(snapshot.reservePriceRangeBeginRate) &&
            reservePriceRangeEndRate.sameNumber(snapshot.reservePriceRangeEndRate) &&
            difficultyCoefficient.sameNumber(snapshot.difficultyCoefficient) &&
            otherGeneralExpenseBaseRate.sameNumber(snapshot.otherGeneralExpenseBaseRate) &&
            generalManagementBaseRate.sameNumber(snapshot.generalManagementBaseRate) &&
            profitBaseRate.sameNumber(snapshot.profitBaseRate) &&
            laborCostBaseRate.sameNumber(snapshot.laborCostBaseRate) &&
            environmentConservationCost == snapshot.environmentConservationCost &&
            subcontractPaymentGuaranteeFee == snapshot.subcontractPaymentGuaranteeFee &&
            remark1 == snapshot.remark1 &&
            remark2 == snapshot.remark2

    private fun OffsetDateTime?.sameInstant(other: OffsetDateTime?): Boolean =
        when {
            this == null && other == null -> true
            this == null || other == null -> false
            else -> isEqual(other)
        }

    private fun BigDecimal?.sameNumber(other: BigDecimal?): Boolean =
        when {
            this == null && other == null -> true
            this == null || other == null -> false
            else -> compareTo(other) == 0
        }

    private fun BidNoticeBaseAmountNormalizeItem.failure(
        errorCode: String,
        errorField: String?,
        message: String,
    ) = BidNoticeBaseAmountNormalizeFailure(itemIndex, bidNtceNo, bidNtceOrd, errorCode, errorField, message, rawItemJson)

    private fun BidNoticeBaseAmountSourcePayloadsRecord.toResult(): BidNoticeBaseAmountSourcePayloadResult =
        BidNoticeBaseAmountSourcePayloadResult(
            id = required(id, "저장된 기초금액 원문 ID가 없습니다."),
            processingJobId = required(processingJobId, "저장된 기초금액 Job ID가 없습니다."),
            collectionRunId = required(collectionRunId, "저장된 기초금액 수집 실행 ID가 없습니다."),
            collectionOperation = collectionOperation.toEnum("저장된 기초금액 수집 작업이 올바르지 않습니다."),
            sourceOperation = sourceOperation.toEnum("저장된 기초금액 원문 API가 올바르지 않습니다."),
            requestScope = requestScope.toEnum("저장된 기초금액 요청 범위가 올바르지 않습니다."),
            requestKey = required(requestKey, "저장된 기초금액 requestKey가 없습니다."),
            requestParams = requestParams.toJsonNode("저장된 기초금액 요청 파라미터가 올바르지 않습니다."),
            targetBidNoticeId = targetBidNoticeId,
            requestedBidNtceNo = requestedBidNtceNo,
            requestedBidNtceOrd = requestedBidNtceOrd,
            manualCollectionRequestId = manualCollectionRequestId,
            itemCount = required(itemCount, "저장된 기초금액 item 수가 없습니다."),
            payloadJson = payloadJson.toJsonNode("저장된 기초금액 원문 JSON이 올바르지 않습니다."),
            fetchedAt = required(fetchedAt, "저장된 기초금액 조회 시각이 없습니다."),
        )

    private fun JsonNode.toJsonbString(): String =
        try {
            jsonMapper.writeValueAsString(this)
        } catch (exception: JacksonException) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "기초금액 JSON을 저장 형식으로 변환할 수 없습니다.")
        }

    private fun JSONB?.toJsonNode(message: String): JsonNode {
        val value = required(this, message)
        return try {
            jsonMapper.readTree(value.data())
        } catch (exception: JacksonException) {
            persistenceError(message)
        }
    }

    private inline fun <reified T : Enum<T>> String?.toEnum(message: String): T =
        try {
            enumValueOf(required(this, message))
        } catch (exception: IllegalArgumentException) {
            persistenceError(message)
        }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private sealed interface NormalizeDecision {
        data object APPLY : NormalizeDecision

        data object EXCLUDED : NormalizeDecision

        data class Failed(
            val errorCode: String,
            val errorField: String?,
            val message: String,
        ) : NormalizeDecision
    }

    private data class NoticeMatch(
        val id: Long,
        val bidNtceNo: String,
        val bidNtceOrd: String,
        val bidEndDate: OffsetDateTime?,
    )

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeBaseAmountSourcePayloadPersistenceAdapter::class.java)
        private const val REVIEW_APPROVED = "APPROVED"
        private const val REVIEW_NEEDED = "NEEDS_REVIEW"
        private const val RESOLUTION_OPEN = "OPEN"
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
        private const val EXHAUSTED_REASON = "DEADLINE_GRACE_PERIOD_EXPIRED"
    }
}
