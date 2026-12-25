package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountNormalizationUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountNormalizationEvidencePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueStateSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionLifecycleSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountNormalizeResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentKey
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNotice
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNoticeKey
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTargetObservation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.OffsetDateTime

/** 준비된 candidate의 값 적용, whole-set 조정과 lifecycle을 한 transaction에서 조합한다. */
@Service
class BidNoticeBaseAmountNormalizationService(
    private val evidencePort: BidNoticeBaseAmountNormalizationEvidencePort,
    private val collectionStatePort: BidNoticeBaseAmountCollectionStatePort,
    private val aValueStatePort: BidNoticeAValueStatePort,
    private val aValueNormalizationService: BidNoticeAValueNormalizationService,
    private val officialValueApplier: BidNoticeBaseAmountOfficialValueApplier,
    private val completeSnapshotReconciler: BidNoticeBaseAmountCompleteSnapshotReconciler,
) : BidNoticeBaseAmountNormalizationUseCase {
    /** state를 먼저 잠근 뒤 candidate 적용과 complete snapshot 조정을 원자적으로 실행한다. */
    override fun normalize(command: BidNoticeBaseAmountNormalizeCommand): BidNoticeBaseAmountNormalizeResult {
        validatePreparedCounts(command)
        val notices = findNotices(command.items)
        val targetNotice = findTargetNotice(command)
        val noticeIds = (notices.values.map { it.id } + listOfNotNull(targetNotice?.id)).distinct().sorted()
        val states = collectionStatePort.lockAll(noticeIds).toMutableMap()
        validateBusinessTypes(command, notices.values, targetNotice)
        val aValues = lockAValues(command, noticeIds)
        val components = lockAComponents(command, aValues)
        val failures = command.failures.toMutableList()
        val validItems = command.items.filter { validateItem(command, notices, it, failures) }
        val validKeys = validItems.map { it.itemIdentity() }.toSet()
        val validCandidates = command.valueCandidates.filter { it.itemIdentity() in validKeys }
        val aValidation = validateAValueCandidates(command, validCandidates, validItems, notices, aValues, components, failures)

        evidencePort.saveCandidates(command)
        val publishedNoticeIds = officialValueApplier.apply(command, notices, aValidation.candidates, states)
        publishedNoticeIds.forEach { noticeId -> states[noticeId] = markPublished(states, noticeId, command.normalizedAt) }
        applyAValues(command, aValidation.candidates, notices, aValues, components)

        val failedIndexes = failures.map(BidNoticeBaseAmountNormalizeFailure::itemIndex).toSet()
        command.items
            .filterNot { it.itemIndex in failedIndexes || it.itemIndex in aValidation.excludedItemIndexes }
            .mapNotNull { notices[it.noticeKey()] }
            .distinctBy(BidNoticeBaseAmountNotice::id)
            .forEach { notice -> advanceSuccessfulLifecycle(command, notice, states, aValues) }
        if (isNormalZero(command, failures) || isOnlyOtherOrdItems(command, failures)) {
            advanceSuccessfulLifecycle(
                command,
                required(targetNotice, "정상 0건 대상 공고를 찾을 수 없습니다."),
                states,
                aValues,
            )
        }

        evidencePort.saveFailures(command, failures)
        logFailureSummary(command, failures)
        command.completeSnapshot?.takeIf { failures.isEmpty() && aValidation.excludedItemIndexes.isEmpty() }?.let {
            val notice = required(targetNotice, "완전 단건 snapshot 대상 공고를 찾을 수 없습니다.")
            val reconciled =
                completeSnapshotReconciler.reconcile(
                    command,
                    required(states[notice.id], "완전 단건 snapshot state가 없습니다."),
                )
            if (reconciled && it.normalItemCount > 0 && notice.id !in publishedNoticeIds) {
                states[notice.id] = markPublished(states, notice.id, command.normalizedAt)
            }
        }
        val excluded = command.excludedItemCount + aValidation.excludedItemIndexes.size
        val succeeded = command.itemCount - failures.size - excluded
        return BidNoticeBaseAmountNormalizeResult(
            sourcePayloadId = command.sourcePayloadId,
            itemCount = command.itemCount,
            succeededItemCount = succeeded,
            failedItemCount = failures.size,
            excludedItemCount = excluded,
            targetObservation = targetObservation(command, succeeded, failures.size, excluded),
        )
    }

    /**
     * 실패한 item이 있으면 오류 코드별 건수를 한 줄로 남긴다.
     * 실패 코드는 DB에만 저장돼 운영 로그로는 원문 실패(예: 창 수집 실패) 원인을 알 수 없었다.
     * 원문 행·공고번호는 남기지 않고 원문 ID와 코드별 건수만 남긴다.
     */
    private fun logFailureSummary(
        command: BidNoticeBaseAmountNormalizeCommand,
        failures: List<BidNoticeBaseAmountNormalizeFailure>,
    ) {
        if (failures.isEmpty()) return
        val errorCodes =
            failures
                .groupingBy(BidNoticeBaseAmountNormalizeFailure::errorCode)
                .eachCount()
                .entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .joinToString(",") { "${it.key}:${it.value}" }
        AppLog.warn(
            log,
            "BASE_AMOUNT_NORMALIZE_ITEMS_FAILED",
            "기초금액 원문 item 일부 또는 전부를 처리하지 못했습니다. " +
                "sourcePayloadId=${command.sourcePayloadId} sourceOperation=${command.sourceOperation} " +
                "businessType=${command.businessType} requestScope=${command.requestScope} " +
                "itemCount=${command.itemCount} failedItemCount=${failures.size} errorCodes=$errorCodes",
        )
    }

    /** 원문 성공·실패·제외 건수와 identity별 DB candidate 수를 서로 독립적으로 검산한다. */
    private fun validatePreparedCounts(command: BidNoticeBaseAmountNormalizeCommand) {
        if (command.items.size + command.failures.size + command.excludedItemCount != command.itemCount) {
            invariantError("준비된 기초금액 원문 처리 건수 합계가 일치하지 않습니다.")
        }
        if (command.valueCandidates.size > command.items.size ||
            command.valueCandidates
                .map { it.itemIdentity() }
                .distinct()
                .size != command.valueCandidates.size
        ) {
            invariantError("identity별 DB 적용 candidate 수가 준비된 성공 item과 일치하지 않습니다.")
        }
    }

    private fun findNotices(items: List<BidNoticeBaseAmountNormalizeItem>): Map<BidNoticeBaseAmountNoticeKey, BidNoticeBaseAmountNotice> =
        evidencePort.findNotices(items.map { it.noticeKey() })

    /** state 잠금 직후 item 공고와 단건 target의 실제 업무 유형을 원문 계약과 대조한다. */
    private fun validateBusinessTypes(
        command: BidNoticeBaseAmountNormalizeCommand,
        itemNotices: Collection<BidNoticeBaseAmountNotice>,
        targetNotice: BidNoticeBaseAmountNotice?,
    ) {
        val mismatch =
            (itemNotices + listOfNotNull(targetNotice))
                .distinctBy(BidNoticeBaseAmountNotice::id)
                .firstOrNull { it.businessType != command.businessType }
                ?: return
        throw NaraSourcePayloadJobPermanentException(
            "기초금액 원문 업무 유형과 실제 공고 업무 유형이 일치하지 않습니다. " +
                "sourcePayloadId=${command.sourcePayloadId}, bidNoticeId=${mismatch.id}, " +
                "commandBusinessType=${command.businessType}, actualBusinessType=${mismatch.businessType}",
        )
    }

    /** 단건 target의 ID와 요청 공고번호·차수가 같은 활성 공고를 가리키는지 검증한다. */
    private fun findTargetNotice(command: BidNoticeBaseAmountNormalizeCommand): BidNoticeBaseAmountNotice? {
        val targetId = command.targetBidNoticeId ?: return null
        val notice = evidencePort.findNotice(targetId) ?: return null
        if (notice.key.bidNtceNo != command.requestedBidNtceNo || notice.key.bidNtceOrd != command.requestedBidNtceOrd) {
            invariantError("단건 재확인 대상 ID와 요청 공고번호·차수가 일치하지 않습니다. bidNoticeId=$targetId")
        }
        return notice
    }

    /** 파싱 성공 item이 활성 공고와 단건 target에 속하는지 저장 전에 확인한다. */
    private fun validateItem(
        command: BidNoticeBaseAmountNormalizeCommand,
        notices: Map<BidNoticeBaseAmountNoticeKey, BidNoticeBaseAmountNotice>,
        item: BidNoticeBaseAmountNormalizeItem,
        failures: MutableList<BidNoticeBaseAmountNormalizeFailure>,
    ): Boolean {
        val notice = notices[item.noticeKey()]
        if (notice == null) {
            failures += item.failure("NOTICE_NOT_FOUND", null, "기초금액을 저장할 활성 공고를 찾을 수 없습니다.")
            return false
        }
        if (command.targetBidNoticeId != null && notice.id != command.targetBidNoticeId) {
            failures +=
                item.failure(
                    "TARGET_NOTICE_MISMATCH",
                    null,
                    "단건 요청 target 공고 ID와 응답 공고가 일치하지 않습니다.",
                )
            return false
        }
        return true
    }

    /** 공사 candidate의 A 상태 결정을 먼저 수행해 적용·제외·실패 항목을 분리한다. */
    private fun validateAValueCandidates(
        command: BidNoticeBaseAmountNormalizeCommand,
        candidates: List<BidNoticeBaseAmountNormalizeItem>,
        validItems: List<BidNoticeBaseAmountNormalizeItem>,
        notices: Map<BidNoticeBaseAmountNoticeKey, BidNoticeBaseAmountNotice>,
        aValues: MutableMap<Long, BidNoticeAValueState>,
        components: Map<BidNoticeAValueComponentKey, BidNoticeAValueComponentState>,
        failures: MutableList<BidNoticeBaseAmountNormalizeFailure>,
    ): AValidationResult {
        if (command.businessType != BidType.CONSTRUCTION) return AValidationResult(candidates, emptySet())
        val excludedIndexes = linkedSetOf<Int>()
        val applicable =
            candidates.filter { candidate ->
                val notice = required(notices[candidate.noticeKey()], "A candidate의 활성 공고가 없습니다.")
                val state = required(aValues[notice.id], "공고 A state가 없습니다. bidNoticeId=${notice.id}")
                when (
                    val decision =
                        aValueNormalizationService.decide(
                            command.sourceOperation,
                            candidate.aValueSnapshot,
                            state,
                            components,
                        )
                ) {
                    BidNoticeAValueNormalizeDecision.APPLY -> true
                    BidNoticeAValueNormalizeDecision.EXCLUDED -> {
                        excludedIndexes += validItems.filter { it.itemIdentity() == candidate.itemIdentity() }.map { it.itemIndex }
                        false
                    }
                    is BidNoticeAValueNormalizeDecision.Failed -> {
                        validItems.filter { it.itemIdentity() == candidate.itemIdentity() }.forEach {
                            failures += it.failure(decision.errorCode, null, decision.message)
                        }
                        false
                    }
                }
            }
        return AValidationResult(applicable, excludedIndexes)
    }

    /** 공사 candidate에 한해서만 기존 A값 component에 적용을 위임한다. */
    private fun applyAValues(
        command: BidNoticeBaseAmountNormalizeCommand,
        candidates: List<BidNoticeBaseAmountNormalizeItem>,
        notices: Map<BidNoticeBaseAmountNoticeKey, BidNoticeBaseAmountNotice>,
        aValues: MutableMap<Long, BidNoticeAValueState>,
        components: MutableMap<BidNoticeAValueComponentKey, BidNoticeAValueComponentState>,
    ) {
        if (command.businessType != BidType.CONSTRUCTION) return
        candidates.forEach { item ->
            val notice = required(notices[item.noticeKey()], "A 적용 candidate의 활성 공고가 없습니다.")
            val current = required(aValues[notice.id], "공고 A state가 없습니다. bidNoticeId=${notice.id}")
            aValues[notice.id] =
                aValueNormalizationService.apply(
                    sourcePayloadId = command.sourcePayloadId,
                    sourceOperation = command.sourceOperation,
                    sourceItemIndex = item.itemIndex,
                    snapshot = item.aValueSnapshot,
                    current = current,
                    components = components,
                    savedAt = command.normalizedAt,
                )
        }
    }

    /** 물품·용역이 A 상태를 잠그거나 변경하지 않도록 공사에서만 A state를 잠근다. */
    private fun lockAValues(
        command: BidNoticeBaseAmountNormalizeCommand,
        noticeIds: List<Long>,
    ): MutableMap<Long, BidNoticeAValueState> =
        if (command.businessType == BidType.CONSTRUCTION) aValueStatePort.lockAll(noticeIds).toMutableMap() else mutableMapOf()

    /** 공사에서 잠근 A state에 속한 구성항목만 이어서 잠근다. */
    private fun lockAComponents(
        command: BidNoticeBaseAmountNormalizeCommand,
        aValues: Map<Long, BidNoticeAValueState>,
    ): MutableMap<BidNoticeAValueComponentKey, BidNoticeAValueComponentState> =
        if (command.businessType == BidType.CONSTRUCTION) {
            aValueStatePort.lockComponents(aValues.values.map { it.id }).toMutableMap()
        } else {
            mutableMapOf()
        }

    /** 활성 공식 값이 확인된 공고의 publication 상태를 PUBLISHED로 올린다. */
    private fun markPublished(
        states: Map<Long, BidNoticeBaseAmountCollectionState>,
        noticeId: Long,
        updatedAt: OffsetDateTime,
    ): BidNoticeBaseAmountCollectionState {
        val state = required(states[noticeId], "공고 기초금액 collection state가 없습니다. bidNoticeId=$noticeId")
        collectionStatePort.markPublished(state.id, updatedAt)
        return state.copy(
            publicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            recheckEndedAt = null,
            recheckEndReason = null,
        )
    }

    /** 정상 항목 또는 정상 0건 관찰 뒤 업무 유형에 허용된 lifecycle만 전진시킨다. */
    private fun advanceSuccessfulLifecycle(
        command: BidNoticeBaseAmountNormalizeCommand,
        notice: BidNoticeBaseAmountNotice,
        states: MutableMap<Long, BidNoticeBaseAmountCollectionState>,
        aValues: MutableMap<Long, BidNoticeAValueState>,
    ) {
        if (command.sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) {
            advanceCollectionLifecycle(command, notice, states, aValues)
        }
        if (command.businessType == BidType.CONSTRUCTION) advanceAValueLifecycle(command, notice, aValues)
    }

    /** BASE_AMOUNT 관찰 시각으로 기초금액 lifecycle을 전진시키고 필요한 공사 A 상태를 종료한다. */
    private fun advanceCollectionLifecycle(
        command: BidNoticeBaseAmountNormalizeCommand,
        notice: BidNoticeBaseAmountNotice,
        states: MutableMap<Long, BidNoticeBaseAmountCollectionState>,
        aValues: MutableMap<Long, BidNoticeAValueState>,
    ) {
        val current = required(states[notice.id], "공고 기초금액 collection state가 없습니다. bidNoticeId=${notice.id}")
        val decision = BidNoticeBaseAmountLifecyclePolicy.advanceCollectionState(current, command.checkedAt, notice.recheckBaseDate)
        decision.state?.let { state ->
            collectionStatePort.saveLifecycle(state.toSaveCommand(command.normalizedAt))
            states[notice.id] = state
        }
        if (decision.exhaustWaitingAValue && command.businessType == BidType.CONSTRUCTION) {
            val currentA = required(aValues[notice.id], "공고 A state가 없습니다. bidNoticeId=${notice.id}")
            BidNoticeBaseAmountLifecyclePolicy.exhaustWaitingAValue(currentA, command.checkedAt)?.let { exhausted ->
                aValueStatePort.saveState(BidNoticeAValueStateSaveCommand(exhausted, command.normalizedAt))
                aValues[notice.id] = exhausted
            }
        }
    }

    /** 공사 A 관찰 시각으로 A값 lifecycle을 전진시킨다. */
    private fun advanceAValueLifecycle(
        command: BidNoticeBaseAmountNormalizeCommand,
        notice: BidNoticeBaseAmountNotice,
        aValues: MutableMap<Long, BidNoticeAValueState>,
    ) {
        val current = required(aValues[notice.id], "공고 A state가 없습니다. bidNoticeId=${notice.id}")
        BidNoticeBaseAmountLifecyclePolicy.advanceAValueState(current, command.checkedAt, notice.recheckBaseDate)?.let { state ->
            aValueStatePort.saveState(BidNoticeAValueStateSaveCommand(state, command.normalizedAt))
            aValues[notice.id] = state
        }
    }

    /** 명시적으로 complete 판정된 정상 0건만 lifecycle 성공 관찰로 인정한다. */
    private fun isNormalZero(
        command: BidNoticeBaseAmountNormalizeCommand,
        failures: List<BidNoticeBaseAmountNormalizeFailure>,
    ): Boolean = command.completeSnapshot?.normalItemCount == 0 && failures.isEmpty() && command.itemCount == 0

    /**
     * 공고번호로 조회한 단건 응답이 모두 다른 차수 행이면 요청 차수에는 값이 없다는 관찰로 보고 일정을 전진시킨다.
     * 나라장터는 최신 차수 행만 돌려주므로, 이 경우 일정을 그대로 두면 같은 대상이 매번 다시 선택돼 재확인 큐가 멈춘다.
     * 기초금액 칸이 빈 행(아직 미등록)도 파서가 제외로 세므로 같은 규칙으로 일정을 전진시킨다.
     * 기초금액 조회(BASE_AMOUNT)이고 첫 페이지에서 전체 건수를 다 받은 응답만 인정한다. 뒤 페이지에 요청 차수가 남았을 수
     * 있는 응답이나 A값 조회 응답은 기존 0건 규칙처럼 일정을 바꾸지 않는다.
     * 기존 값을 지우는 complete snapshot 조정은 하지 않는다.
     */
    private fun isOnlyOtherOrdItems(
        command: BidNoticeBaseAmountNormalizeCommand,
        failures: List<BidNoticeBaseAmountNormalizeFailure>,
    ): Boolean =
        command.sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT &&
            command.requestScope == BidNoticeBaseAmountRequestScope.BID_NOTICE &&
            command.targetBidNoticeId != null &&
            command.wholeFirstPage &&
            failures.isEmpty() &&
            command.items.isEmpty() &&
            command.itemCount > 0 &&
            command.excludedItemCount == command.itemCount

    /** raw item 처리 건수와 complete 0건 근거로 단건 target 결과를 확정한다. */
    private fun targetObservation(
        command: BidNoticeBaseAmountNormalizeCommand,
        succeededItemCount: Int,
        failedItemCount: Int,
        excludedItemCount: Int,
    ): BidNoticeBaseAmountTargetObservation =
        when {
            command.requestScope == BidNoticeBaseAmountRequestScope.WINDOW -> BidNoticeBaseAmountTargetObservation.NOT_APPLICABLE
            succeededItemCount > 0 -> BidNoticeBaseAmountTargetObservation.SUCCESS
            command.completeSnapshot?.normalItemCount == 0 && failedItemCount == 0 -> BidNoticeBaseAmountTargetObservation.NO_DATA
            failedItemCount == 0 && excludedItemCount == command.itemCount -> BidNoticeBaseAmountTargetObservation.NO_DATA
            else -> BidNoticeBaseAmountTargetObservation.FAILURE
        }

    private fun BidNoticeBaseAmountCollectionState.toSaveCommand(updatedAt: OffsetDateTime) =
        BidNoticeBaseAmountCollectionLifecycleSaveCommand(
            stateId = id,
            publicationStatus = publicationStatus,
            lastCheckedAt = lastCheckedAt,
            nextCheckAt = nextCheckAt,
            recheckEndedAt = recheckEndedAt,
            recheckEndReason = recheckEndReason,
            updatedAt = updatedAt,
        )

    private fun BidNoticeBaseAmountNormalizeItem.noticeKey() = BidNoticeBaseAmountNoticeKey(bidNtceNo, bidNtceOrd)

    private fun BidNoticeBaseAmountNormalizeItem.itemIdentity() = Triple(bidNtceNo, bidNtceOrd, identity)

    private fun BidNoticeBaseAmountNormalizeItem.failure(
        errorCode: String,
        errorField: String?,
        message: String,
    ) = BidNoticeBaseAmountNormalizeFailure(itemIndex, bidNtceNo, bidNtceOrd, errorCode, errorField, message, rawItemJson)

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: invariantError(message)

    private fun invariantError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class AValidationResult(
        val candidates: List<BidNoticeBaseAmountNormalizeItem>,
        val excludedItemIndexes: Set<Int>,
    )

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeBaseAmountNormalizationService::class.java)
    }
}
