package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessClaim
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessPayload
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReviewPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentReprocessFinalizeCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentInclusionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReprocessStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReviewStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentFreshnessDecision
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentFreshnessPolicy
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentVersion
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeAValueComponentDefinitionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeAValueComponentReprocessRequestsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.jooq.impl.DSL.row
import org.springframework.stereotype.Repository
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.OffsetDateTime

/** A 구성항목 정의 검토와 제한된 원문 재처리 상태를 저장한다. */
@Repository
class BidNoticeAValueComponentReviewPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeAValueComponentReviewPort {
    // 단가계약 소수 기초금액(bssamt)이 따옴표 없는 숫자로 저장돼 있어도 double로 거치지 않고 그대로 읽는다.
    private val jsonMapper = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()

    override fun findReviewTargets(limit: Int): List<BidNoticeAValueComponentReviewResult> =
        dsl
            .selectFrom(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
            .where(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.REVIEW_STATUS.eq(BidNoticeAValueComponentReviewStatus.NEEDS_REVIEW.name))
            .orderBy(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.FIRST_SEEN_AT, BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.ID)
            .limit(limit)
            .fetch { it.toReviewResult(null, false) }

    override fun approve(
        command: BidNoticeAValueComponentApproveCommand,
        approvedAt: OffsetDateTime,
    ): BidNoticeAValueComponentReviewResult {
        val sourceFieldSubquery =
            DSL
                .select(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.SOURCE_AMOUNT_FIELD)
                .from(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
                .where(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.ID.eq(command.definitionId))
        val lockedDefinitions =
            dsl
                .selectFrom(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
                .where(
                    BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.ID
                        .eq(command.definitionId)
                        .or(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.SOURCE_AMOUNT_FIELD.eq(sourceFieldSubquery))
                        .or(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.COMPONENT_CODE.eq(command.componentCode)),
                ).orderBy(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.ID)
                .forUpdate()
                .fetch()
        val candidate =
            lockedDefinitions.firstOrNull { it.id == command.definitionId }
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "검토할 A 구성항목 정의를 찾을 수 없습니다.")
        val existingRequest = findReprocessRequestForUpdate(command.definitionId)
        if (candidate.reviewStatus == BidNoticeAValueComponentReviewStatus.APPROVED.name) {
            validateApprovedReplay(candidate, existingRequest, command)
            return candidate.toReviewResult(existingRequest?.id, true)
        }
        validateCandidate(candidate, command)

        val previousDefinitions =
            lockedDefinitions.filter {
                it.id != candidate.id &&
                    it.reviewStatus == BidNoticeAValueComponentReviewStatus.APPROVED.name &&
                    it.effectiveTo == null &&
                    (it.sourceAmountField == candidate.sourceAmountField || it.componentCode == command.componentCode)
            }
        val previousRequests = lockReprocessRequests(previousDefinitions.mapNotNull { it.id })
        previousDefinitions.forEach { previous ->
            validatePreviousDefinition(previous, previousRequests[previous.id])
            val previousFrom = previous.effectiveFrom
            if (previousFrom != null && !previousFrom.isBefore(command.effectiveFrom)) {
                invalidInput("신규 적용 시작 시각은 이전 A 구성항목 정의보다 뒤여야 합니다.")
            }
        }
        previousDefinitions.forEach { previous ->
            dsl
                .update(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
                .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.EFFECTIVE_TO, command.effectiveFrom)
                .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.UPDATED_AT, approvedAt)
                .where(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.ID.eq(previous.id))
                .execute()
        }

        dsl
            .update(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.COMPONENT_CODE, command.componentCode)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.COMPONENT_NAME, command.componentName)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.REVIEW_STATUS, BidNoticeAValueComponentReviewStatus.APPROVED.name)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.INCLUSION_MODE, command.inclusionMode.name)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.SOURCE_FLAG_FIELD, command.sourceFlagField)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.EFFECTIVE_FROM, command.effectiveFrom)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.EFFECTIVE_TO, command.effectiveTo)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.OFFICIAL_SOURCE, command.officialSource)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.OFFICIAL_VERSION, command.officialVersion)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.APPROVED_BY, command.approvedBy)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.APPROVED_AT, approvedAt)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.UPDATED_AT, approvedAt)
            .where(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.ID.eq(command.definitionId))
            .execute()
        val requestId =
            dsl
                .insertInto(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS)
                .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.COMPONENT_DEFINITION_ID, command.definitionId)
                .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.REPROCESS_FROM_AT, command.effectiveFrom)
                .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.STATUS, BidNoticeAValueComponentReprocessStatus.PENDING.name)
                .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.CREATED_AT, approvedAt)
                .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.UPDATED_AT, approvedAt)
                .returning(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID)
                .fetchOne(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID)
                ?: consistencyError("승인된 A 구성항목 재처리 요청을 만들 수 없습니다.")
        return requireDefinition(command.definitionId).toReviewResult(requestId, false)
    }

    override fun reject(
        definitionId: Long,
        rejectedAt: OffsetDateTime,
    ): BidNoticeAValueComponentReviewResult {
        val record =
            dsl
                .selectFrom(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
                .where(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.ID.eq(definitionId))
                .forUpdate()
                .fetchOne()
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "검토할 A 구성항목 정의를 찾을 수 없습니다.")
        if (record.reviewStatus == BidNoticeAValueComponentReviewStatus.REJECTED.name) {
            return record.toReviewResult(null, true)
        }
        if (record.reviewStatus != BidNoticeAValueComponentReviewStatus.NEEDS_REVIEW.name) {
            invalidInput("승인된 A 구성항목 정의는 거절할 수 없습니다.")
        }
        dsl
            .update(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.REVIEW_STATUS, BidNoticeAValueComponentReviewStatus.REJECTED.name)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.REJECTED_AT, rejectedAt)
            .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.UPDATED_AT, rejectedAt)
            .where(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.ID.eq(definitionId))
            .execute()
        return requireDefinition(definitionId).toReviewResult(null, false)
    }

    override fun claimNextBatch(currentAt: OffsetDateTime): BidNoticeAValueComponentReprocessClaim? {
        val staleAt = currentAt.minus(STALE_PROCESSING_DURATION)
        val candidate =
            dsl
                .select(
                    BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID,
                    BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.COMPONENT_DEFINITION_ID,
                ).from(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS)
                .where(
                    BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.STATUS
                        .eq(BidNoticeAValueComponentReprocessStatus.PENDING.name)
                        .or(
                            BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.STATUS
                                .eq(BidNoticeAValueComponentReprocessStatus.PROCESSING.name)
                                .and(
                                    BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.NEXT_RETRY_AT
                                        .le(currentAt)
                                        .or(
                                            BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.NEXT_RETRY_AT
                                                .isNull
                                                .and(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.UPDATED_AT.le(staleAt)),
                                        ),
                                ),
                        ),
                ).orderBy(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID)
                .limit(1)
                .fetchOne()
                ?: return null
        val definitionId =
            candidate[BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.COMPONENT_DEFINITION_ID]
                ?: consistencyError("재처리 요청의 A 구성항목 정의 ID가 없습니다.")
        val definition = lockDefinition(definitionId)
        val request = lockReprocessRequest(candidate[BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID]!!)
        if (!request.isClaimable(currentAt, staleAt)) return null

        dsl
            .update(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.STATUS, BidNoticeAValueComponentReprocessStatus.PROCESSING.name)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.CONSECUTIVE_FAILURE_COUNT, 0)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ERROR_CODE, null as String?)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ERROR_MESSAGE, null as String?)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.STARTED_AT,
                request.startedAt ?: currentAt,
            ).set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.UPDATED_AT, currentAt)
            .where(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID.eq(request.id))
            .execute()
        return request.toClaim(definition)
    }

    /** BASE_AMOUNT와 A_VALUE를 모두 유지하되 공사 원문만 A 구성항목 재처리 대상으로 조회한다. */
    override fun findPayloadBatch(
        claim: BidNoticeAValueComponentReprocessClaim,
        limit: Int,
    ): List<BidNoticeAValueComponentReprocessPayload> =
        dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID.gt(claim.lastSourcePayloadId ?: 0L))
            .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT.ge(claim.reprocessFromAt))
            .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.BUSINESS_TYPE.eq(BidType.CONSTRUCTION.name))
            .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID)
            .limit(limit)
            .fetch {
                BidNoticeAValueComponentReprocessPayload(
                    sourcePayloadId = it.id!!,
                    sourceOperation = enumValueOf(it.sourceOperation!!),
                    businessType = enumValueOf(it.businessType!!),
                    fetchedAt = it.fetchedAt!!,
                    payloadJson = jsonMapper.readTree(it.payloadJson!!.data()),
                )
            }

    override fun finalizeBatch(command: BidNoticeAValueComponentReprocessFinalizeCommand): Boolean {
        val definition = lockDefinition(command.claim.definitionId)
        val request = lockReprocessRequest(command.claim.requestId)
        if (
            request.status != BidNoticeAValueComponentReprocessStatus.PROCESSING.name ||
            request.lastSourcePayloadId != command.claim.lastSourcePayloadId
        ) {
            return false
        }
        if (definition.reviewStatus != BidNoticeAValueComponentReviewStatus.APPROVED.name) {
            consistencyError("재처리 중인 A 구성항목 정의가 승인 상태가 아닙니다.")
        }

        var succeeded = 0
        var failed = 0
        val notices = findNotices(command.items)
        val aValues = lockAValues(notices.values)
        val componentVersions =
            lockComponentVersions(
                aValueIds = aValues.values.mapNotNull { it.id },
                definitionId = definition.id!!,
            )
        command.items.sortedWith(compareBy({ it.sourcePayloadId }, { it.itemIndex })).forEach { item ->
            if (item.errorCode != null) {
                saveFailure(command.claim.requestId, item, command.finalizedAt)
                failed += 1
                return@forEach
            }
            val noticeId = notices[item.bidNtceNo to item.bidNtceOrd]
            if (noticeId == null) {
                saveFailure(
                    command.claim.requestId,
                    item.copy(
                        errorCode = "NOTICE_NOT_FOUND",
                        errorMessage = "A 구성항목을 재처리할 활성 공고를 찾을 수 없습니다.",
                    ),
                    command.finalizedAt,
                )
                failed += 1
                return@forEach
            }
            if (item.included == null) {
                succeeded += 1
                return@forEach
            }
            val aValue =
                aValues[noticeId]
                    ?: consistencyError("A 구성항목 재처리 대상의 A 상태 행이 없습니다. bidNoticeId=$noticeId")
            if (aValue.acquisitionStatus == BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE.name || aValue.isApplicable != true) {
                succeeded += 1
                return@forEach
            }
            val incoming = item.toComponentVersion()
            when (BidNoticeAValueComponentFreshnessPolicy.decide(componentVersions[aValue.id], incoming)) {
                BidNoticeAValueComponentFreshnessDecision.CONFLICT -> {
                    saveFailure(
                        command.claim.requestId,
                        item.copy(
                            errorCode = "A_VALUE_COMPONENT_SOURCE_TIME_CONFLICT",
                            errorMessage = "같은 A 구성항목 출처와 시각의 공식 값이 서로 다릅니다.",
                        ),
                        command.finalizedAt,
                    )
                    failed += 1
                }

                BidNoticeAValueComponentFreshnessDecision.KEEP -> succeeded += 1
                BidNoticeAValueComponentFreshnessDecision.APPLY -> {
                    upsertComponent(aValue.id!!, definition.id!!, item, command.finalizedAt)
                    componentVersions[aValue.id!!] = incoming
                    succeeded += 1
                }
            }
        }

        val lastPayloadId = command.payloads.maxOfOrNull { it.sourcePayloadId } ?: request.lastSourcePayloadId
        val terminal = !command.hasMore
        dsl
            .update(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS)
            .set(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.STATUS,
                if (terminal) {
                    BidNoticeAValueComponentReprocessStatus.COMPLETED.name
                } else {
                    BidNoticeAValueComponentReprocessStatus.PENDING.name
                },
            ).set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.LAST_SOURCE_PAYLOAD_ID, lastPayloadId)
            .set(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.PROCESSED_PAYLOAD_COUNT,
                request.processedPayloadCount!! + command.payloads.size,
            ).set(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.SUCCEEDED_ITEM_COUNT,
                request.succeededItemCount!! + succeeded,
            ).set(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.FAILED_ITEM_COUNT,
                request.failedItemCount!! + failed,
            ).set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.CONSECUTIVE_FAILURE_COUNT, 0)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ERROR_CODE, null as String?)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ERROR_MESSAGE, null as String?)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.COMPLETED_AT,
                if (terminal) command.finalizedAt else null,
            ).set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.UPDATED_AT, command.finalizedAt)
            .where(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID.eq(request.id))
            .execute()
        return true
    }

    override fun recordTransientFailure(
        requestId: Long,
        previousFailureCount: Int,
        failedAt: OffsetDateTime,
        errorCode: String,
        errorMessage: String,
    ) {
        val requestSnapshot = requireReprocessRequest(requestId)
        lockDefinition(requestSnapshot.componentDefinitionId!!)
        val request = lockReprocessRequest(requestId)
        if (request.status != BidNoticeAValueComponentReprocessStatus.PROCESSING.name) return
        val failureCount = previousFailureCount + 1
        val exhausted = failureCount >= MAX_CONSECUTIVE_FAILURES
        dsl
            .update(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS)
            .set(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.STATUS,
                if (exhausted) BidNoticeAValueComponentReprocessStatus.FAILED.name else request.status,
            ).set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.CONSECUTIVE_FAILURE_COUNT, failureCount)
            .set(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ERROR_CODE,
                if (exhausted) RETRY_EXHAUSTED else errorCode,
            ).set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_LENGTH))
            .set(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.NEXT_RETRY_AT,
                if (exhausted) null else failedAt.plus(RETRY_DELAYS[failureCount - 1]),
            ).set(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.COMPLETED_AT,
                if (exhausted) failedAt else null,
            ).set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.UPDATED_AT, failedAt)
            .where(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID.eq(requestId))
            .execute()
    }

    override fun recordPermanentFailure(
        requestId: Long,
        failedAt: OffsetDateTime,
        errorCode: String,
        errorMessage: String,
    ) {
        val requestSnapshot = requireReprocessRequest(requestId)
        lockDefinition(requestSnapshot.componentDefinitionId!!)
        val request = lockReprocessRequest(requestId)
        if (request.status != BidNoticeAValueComponentReprocessStatus.PROCESSING.name) return
        dsl
            .update(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.STATUS, BidNoticeAValueComponentReprocessStatus.FAILED.name)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ERROR_CODE, errorCode)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_LENGTH))
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.COMPLETED_AT, failedAt)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.UPDATED_AT, failedAt)
            .where(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID.eq(requestId))
            .execute()
    }

    override fun retry(
        requestId: Long,
        retriedAt: OffsetDateTime,
    ): BidNoticeAValueComponentReprocessResult {
        val snapshot = requireReprocessRequest(requestId)
        lockDefinition(snapshot.componentDefinitionId!!)
        val request = lockReprocessRequest(requestId)
        val status = enumValueOf<BidNoticeAValueComponentReprocessStatus>(request.status!!)
        if (status == BidNoticeAValueComponentReprocessStatus.COMPLETED) {
            invalidInput("완료된 A 구성항목 재처리 요청은 다시 실행할 수 없습니다.")
        }
        if (status != BidNoticeAValueComponentReprocessStatus.FAILED) {
            return request.toReprocessResult(true)
        }
        dsl
            .update(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.STATUS, BidNoticeAValueComponentReprocessStatus.PENDING.name)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.CONSECUTIVE_FAILURE_COUNT, 0)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ERROR_CODE, null as String?)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ERROR_MESSAGE, null as String?)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.NEXT_RETRY_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.COMPLETED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.UPDATED_AT, retriedAt)
            .where(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID.eq(requestId))
            .execute()
        return requireReprocessRequest(requestId).toReprocessResult(false)
    }

    private fun validateCandidate(
        candidate: BidNoticeAValueComponentDefinitionsRecord,
        command: BidNoticeAValueComponentApproveCommand,
    ) {
        if (candidate.reviewStatus != BidNoticeAValueComponentReviewStatus.NEEDS_REVIEW.name) {
            invalidInput("검토 대기 중인 A 구성항목 정의만 승인할 수 있습니다.")
        }
        if (!COMPONENT_CODE_REGEX.matches(command.componentCode)) {
            invalidInput("componentCode는 대문자, 숫자와 밑줄만 사용할 수 있습니다.")
        }
        if (
            command.inclusionMode == BidNoticeAValueComponentInclusionMode.SOURCE_FLAG &&
            command.sourceFlagField.isNullOrBlank()
        ) {
            invalidInput("SOURCE_FLAG 구성항목은 sourceFlagField가 필요합니다.")
        }
        if (
            command.inclusionMode != BidNoticeAValueComponentInclusionMode.SOURCE_FLAG &&
            command.sourceFlagField != null
        ) {
            invalidInput("SOURCE_FLAG가 아닌 구성항목에는 sourceFlagField를 지정할 수 없습니다.")
        }
        if (command.effectiveTo != null && !command.effectiveFrom.isBefore(command.effectiveTo)) {
            invalidInput("적용 종료 시각은 적용 시작 시각보다 뒤여야 합니다.")
        }
    }

    private fun validateApprovedReplay(
        definition: BidNoticeAValueComponentDefinitionsRecord,
        request: BidNoticeAValueComponentReprocessRequestsRecord?,
        command: BidNoticeAValueComponentApproveCommand,
    ) {
        if (request == null) {
            if (definition.approvedBy == SYSTEM_SEED) {
                conflict("초기 공식 정의는 수동 승인 요청의 중복으로 처리할 수 없습니다.")
            }
            consistencyError("사람이 승인한 A 구성항목 정의에 재처리 요청이 없습니다. definitionId=${definition.id}")
        }
        val sameApproval =
            definition.componentCode == command.componentCode &&
                definition.componentName == command.componentName &&
                definition.inclusionMode == command.inclusionMode.name &&
                definition.sourceFlagField == command.sourceFlagField &&
                definition.effectiveFrom.sameInstant(command.effectiveFrom) &&
                definition.effectiveTo.sameInstant(command.effectiveTo) &&
                definition.officialSource == command.officialSource &&
                definition.officialVersion == command.officialVersion &&
                definition.approvedBy == command.approvedBy
        if (!sameApproval) {
            conflict("이미 확정된 A 구성항목 승인 내용과 현재 요청이 다릅니다.")
        }
    }

    private fun validatePreviousDefinition(
        definition: BidNoticeAValueComponentDefinitionsRecord,
        request: BidNoticeAValueComponentReprocessRequestsRecord?,
    ) {
        if (request == null) {
            val seed =
                definition.approvedBy == SYSTEM_SEED &&
                    definition.firstDetectedSourceOperation == null &&
                    definition.firstDetectedSourcePayloadId == null &&
                    definition.firstDetectedItemIndex == null
            if (!seed) {
                consistencyError("사람이 승인한 A 구성항목 정의에 재처리 요청이 없습니다. definitionId=${definition.id}")
            }
            return
        }
        if (request.status != BidNoticeAValueComponentReprocessStatus.COMPLETED.name) {
            invalidInput("이전 A 구성항목 정의의 재처리를 완료한 뒤 새 버전을 승인할 수 있습니다.")
        }
    }

    private fun lockReprocessRequests(definitionIds: List<Long>): Map<Long, BidNoticeAValueComponentReprocessRequestsRecord> {
        if (definitionIds.isEmpty()) return emptyMap()
        return dsl
            .selectFrom(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS)
            .where(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.COMPONENT_DEFINITION_ID.`in`(definitionIds.sorted()))
            .orderBy(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID)
            .forUpdate()
            .fetch()
            .associateBy { it.componentDefinitionId!! }
    }

    private fun findReprocessRequestForUpdate(definitionId: Long): BidNoticeAValueComponentReprocessRequestsRecord? =
        lockReprocessRequests(listOf(definitionId))[definitionId]

    private fun lockDefinition(definitionId: Long): BidNoticeAValueComponentDefinitionsRecord =
        dsl
            .selectFrom(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
            .where(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.ID.eq(definitionId))
            .forUpdate()
            .fetchOne()
            ?: consistencyError("A 구성항목 정의가 없습니다. definitionId=$definitionId")

    private fun lockReprocessRequest(requestId: Long): BidNoticeAValueComponentReprocessRequestsRecord =
        dsl
            .selectFrom(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS)
            .where(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID.eq(requestId))
            .forUpdate()
            .fetchOne()
            ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "A 구성항목 재처리 요청을 찾을 수 없습니다.")

    private fun requireDefinition(definitionId: Long): BidNoticeAValueComponentDefinitionsRecord =
        dsl
            .selectFrom(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
            .where(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.ID.eq(definitionId))
            .fetchOne()
            ?: consistencyError("A 구성항목 정의가 없습니다. definitionId=$definitionId")

    private fun requireReprocessRequest(requestId: Long): BidNoticeAValueComponentReprocessRequestsRecord =
        dsl
            .selectFrom(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS)
            .where(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_REQUESTS.ID.eq(requestId))
            .fetchOne()
            ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "A 구성항목 재처리 요청을 찾을 수 없습니다.")

    private fun findNotices(items: List<BidNoticeAValueComponentReprocessItem>): Map<Pair<String?, String?>, Long> {
        val keys =
            items
                .filter { it.errorCode == null && it.bidNtceNo != null && it.bidNtceOrd != null }
                .map { row(it.bidNtceNo, it.bidNtceOrd) }
                .distinct()
        if (keys.isEmpty()) return emptyMap()
        return dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .from(BID_NOTICES)
            .where(row(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD).`in`(keys))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetch()
            .associate { (it[BID_NOTICES.BID_NTCE_NO] to it[BID_NOTICES.BID_NTCE_ORD]) to it[BID_NOTICES.ID]!! }
    }

    private fun lockAValues(bidNoticeIds: Collection<Long>) =
        dsl
            .selectFrom(BID_NOTICE_A_VALUES)
            .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.`in`(bidNoticeIds.distinct().sorted()))
            .orderBy(BID_NOTICE_A_VALUES.BID_NOTICE_ID)
            .forUpdate()
            .fetch()
            .associateBy { it.bidNoticeId!! }

    private fun lockComponentVersions(
        aValueIds: Collection<Long>,
        definitionId: Long,
    ): MutableMap<Long, BidNoticeAValueComponentVersion> {
        if (aValueIds.isEmpty()) return mutableMapOf()
        return dsl
            .selectFrom(BID_NOTICE_A_VALUE_COMPONENTS)
            .where(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID.`in`(aValueIds.distinct().sorted()))
            .and(BID_NOTICE_A_VALUE_COMPONENTS.COMPONENT_DEFINITION_ID.eq(definitionId))
            .orderBy(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID)
            .forUpdate()
            .fetch()
            .associate {
                it.aValueId!! to
                    BidNoticeAValueComponentVersion(
                        sourceOperation = enumValueOf(it.sourceOperation!!),
                        sourceAt = it.sourceAt!!,
                        amount = it.amount,
                        included = it.included!!,
                        sourceFlagValue = it.sourceFlagValue,
                    )
            }.toMutableMap()
    }

    private fun BidNoticeAValueComponentReprocessItem.toComponentVersion(): BidNoticeAValueComponentVersion =
        BidNoticeAValueComponentVersion(
            sourceOperation = sourceOperation,
            sourceAt = sourceAt,
            amount = amount,
            included = included!!,
            sourceFlagValue = sourceFlagValue,
        )

    private fun upsertComponent(
        aValueId: Long,
        definitionId: Long,
        item: BidNoticeAValueComponentReprocessItem,
        savedAt: OffsetDateTime,
    ) {
        dsl
            .insertInto(BID_NOTICE_A_VALUE_COMPONENTS)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID, aValueId)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.COMPONENT_DEFINITION_ID, definitionId)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.AMOUNT, item.amount)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.INCLUDED, item.included!!)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_FLAG_VALUE, item.sourceFlagValue)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_PAYLOAD_ID, item.sourcePayloadId)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_OPERATION, item.sourceOperation.name)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_AT, item.sourceAt)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_ITEM_INDEX, item.itemIndex)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.CREATED_AT, savedAt)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.UPDATED_AT, savedAt)
            .onConflict(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID, BID_NOTICE_A_VALUE_COMPONENTS.COMPONENT_DEFINITION_ID)
            .doUpdate()
            .set(BID_NOTICE_A_VALUE_COMPONENTS.AMOUNT, item.amount)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.INCLUDED, item.included!!)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_FLAG_VALUE, item.sourceFlagValue)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_PAYLOAD_ID, item.sourcePayloadId)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_OPERATION, item.sourceOperation.name)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_AT, item.sourceAt)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_ITEM_INDEX, item.itemIndex)
            .set(BID_NOTICE_A_VALUE_COMPONENTS.UPDATED_AT, savedAt)
            .execute()
    }

    private fun saveFailure(
        requestId: Long,
        item: BidNoticeAValueComponentReprocessItem,
        savedAt: OffsetDateTime,
    ) {
        dsl
            .insertInto(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.REPROCESS_REQUEST_ID, requestId)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.SOURCE_PAYLOAD_ID, item.sourcePayloadId)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.ITEM_INDEX, item.itemIndex)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.ERROR_CODE, item.errorCode!!)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.ERROR_FIELD, item.errorField)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.ERROR_MESSAGE, item.errorMessage!!.take(MAX_ERROR_LENGTH))
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.CREATED_AT, savedAt)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.UPDATED_AT, savedAt)
            .onConflict(
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.REPROCESS_REQUEST_ID,
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.SOURCE_PAYLOAD_ID,
                BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.ITEM_INDEX,
            ).doUpdate()
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.ERROR_CODE, item.errorCode)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.ERROR_FIELD, item.errorField)
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.ERROR_MESSAGE, item.errorMessage.take(MAX_ERROR_LENGTH))
            .set(BID_NOTICE_A_VALUE_COMPONENT_REPROCESS_FAILURES.UPDATED_AT, savedAt)
            .execute()
    }

    private fun BidNoticeAValueComponentDefinitionsRecord.toReviewResult(
        requestId: Long?,
        duplicate: Boolean,
    ): BidNoticeAValueComponentReviewResult =
        BidNoticeAValueComponentReviewResult(
            definitionId = id!!,
            componentCode = componentCode,
            sourceAmountField = sourceAmountField!!,
            componentName = componentName,
            reviewStatus = enumValueOf(reviewStatus!!),
            inclusionMode = inclusionMode?.let { enumValueOf<BidNoticeAValueComponentInclusionMode>(it) },
            sourceFlagField = sourceFlagField,
            effectiveFrom = effectiveFrom,
            effectiveTo = effectiveTo,
            firstSeenAt = firstSeenAt,
            reprocessRequestId = requestId,
            duplicate = duplicate,
        )

    private fun BidNoticeAValueComponentReprocessRequestsRecord.toClaim(
        definition: BidNoticeAValueComponentDefinitionsRecord,
    ): BidNoticeAValueComponentReprocessClaim =
        BidNoticeAValueComponentReprocessClaim(
            requestId = id!!,
            definitionId = componentDefinitionId!!,
            sourceAmountField = definition.sourceAmountField!!,
            inclusionMode = definition.inclusionMode!!,
            sourceFlagField = definition.sourceFlagField,
            effectiveFrom = definition.effectiveFrom,
            effectiveTo = definition.effectiveTo,
            reprocessFromAt = reprocessFromAt!!,
            lastSourcePayloadId = lastSourcePayloadId,
            consecutiveFailureCount = consecutiveFailureCount!!,
        )

    private fun BidNoticeAValueComponentReprocessRequestsRecord.toReprocessResult(
        duplicate: Boolean,
    ): BidNoticeAValueComponentReprocessResult =
        BidNoticeAValueComponentReprocessResult(
            requestId = id!!,
            status = enumValueOf(status!!),
            lastSourcePayloadId = lastSourcePayloadId,
            processedPayloadCount = processedPayloadCount!!,
            succeededItemCount = succeededItemCount!!,
            failedItemCount = failedItemCount!!,
            duplicate = duplicate,
        )

    private fun BidNoticeAValueComponentReprocessRequestsRecord.isClaimable(
        currentAt: OffsetDateTime,
        staleAt: OffsetDateTime,
    ): Boolean =
        status == BidNoticeAValueComponentReprocessStatus.PENDING.name ||
            (
                status == BidNoticeAValueComponentReprocessStatus.PROCESSING.name &&
                    (
                        nextRetryAt?.let { !it.isAfter(currentAt) } == true ||
                            (nextRetryAt == null && updatedAt?.let { !it.isAfter(staleAt) } == true)
                    )
            )

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun conflict(message: String): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT, message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private fun OffsetDateTime?.sameInstant(other: OffsetDateTime?): Boolean =
        when {
            this == null -> other == null
            other == null -> false
            else -> isEqual(other)
        }

    private companion object {
        private val COMPONENT_CODE_REGEX = Regex("^[A-Z][A-Z0-9_]{0,99}$")
        private val STALE_PROCESSING_DURATION: Duration = Duration.ofMinutes(5)
        private val RETRY_DELAYS =
            listOf(
                Duration.ofMinutes(1),
                Duration.ofMinutes(2),
                Duration.ofMinutes(4),
                Duration.ofMinutes(8),
            )
        private const val MAX_CONSECUTIVE_FAILURES = 5
        private const val MAX_ERROR_LENGTH = 1000
        private const val RETRY_EXHAUSTED = "RETRY_EXHAUSTED"
        private const val SYSTEM_SEED = "SYSTEM_SEED"
    }
}
