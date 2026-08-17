package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountNormalizationUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountNormalizationEvidencePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountOfficialValuePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueStateSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionLifecycleSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCompleteSnapshotSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountOfficialValueSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountNormalizeResult
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentKey
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNotice
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNoticeKey
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountOfficialValue
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTargetObservation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 준비된 기초금액 payload의 적용 판정과 state/value/A lifecycle orchestration을 담당한다. */
@Service
class BidNoticeBaseAmountNormalizationService(
    private val evidencePort: BidNoticeBaseAmountNormalizationEvidencePort,
    private val collectionStatePort: BidNoticeBaseAmountCollectionStatePort,
    private val officialValuePort: BidNoticeBaseAmountOfficialValuePort,
    private val aValueStatePort: BidNoticeAValueStatePort,
    private val aValueNormalizationService: BidNoticeAValueNormalizationService,
) : BidNoticeBaseAmountNormalizationUseCase {
    /** 고정 잠금 순서 아래 각 항목의 정책 결과를 반영하고 finalizer가 사용할 처리 건수를 반환한다. */
    override fun normalize(command: BidNoticeBaseAmountNormalizeCommand): BidNoticeBaseAmountNormalizeResult {
        val notices = findNotices(command.items)
        val targetNotice = findTargetNotice(command)
        val noticeIds = (notices.values.map { it.id } + listOfNotNull(targetNotice?.id)).distinct().sorted()
        val states = collectionStatePort.lockAll(noticeIds).toMutableMap()
        val officialValues = officialValuePort.lockNoticeValues(noticeIds).toMutableMap()
        val aValues = aValueStatePort.lockAll(noticeIds).toMutableMap()
        val components = aValueStatePort.lockComponents(aValues.values.map { it.id }).toMutableMap()
        val failures = command.failures.toMutableList()
        var succeeded = 0
        var excluded = command.excludedItemCount

        evidencePort.saveCandidates(command)
        command.items.sortedBy { it.itemIndex }.forEach { item ->
            val notice = notices[BidNoticeBaseAmountNoticeKey(item.bidNtceNo, item.bidNtceOrd)]
            if (notice == null) {
                failures += item.failure("NOTICE_NOT_FOUND", null, "기초금액을 저장할 활성 공고를 찾을 수 없습니다.")
                return@forEach
            }
            if (command.targetBidNoticeId != null && notice.id != command.targetBidNoticeId) {
                failures += item.failure("TARGET_NOTICE_MISMATCH", null, "단건 요청 target 공고 ID와 응답 공고가 일치하지 않습니다.")
                return@forEach
            }
            val state = required(states[notice.id], "공고 기초금액 collection state가 없습니다. bidNoticeId=${notice.id}")
            val aValue = required(aValues[notice.id], "공고 A state가 없습니다. bidNoticeId=${notice.id}")
            when (val decision = decide(command, item, officialValues[notice.id], aValue, components)) {
                NormalizeDecision.EXCLUDED -> excluded += 1
                is NormalizeDecision.Failed ->
                    failures += item.failure(decision.errorCode, decision.errorField, decision.message)

                NormalizeDecision.APPLY -> {
                    states[notice.id] = applyOfficialValue(command, item, state, officialValues)
                    aValues[notice.id] =
                        aValueNormalizationService.apply(
                            sourcePayloadId = command.sourcePayloadId,
                            sourceOperation = command.sourceOperation,
                            sourceItemIndex = item.itemIndex,
                            snapshot = item.aValueSnapshot,
                            current = aValue,
                            components = components,
                            savedAt = command.normalizedAt,
                        )
                    advanceSuccessfulLifecycle(command, notice, states, aValues)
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
            advanceSuccessfulLifecycle(
                command,
                required(targetNotice, "단건 재확인 대상 공고를 찾을 수 없습니다."),
                states,
                aValues,
            )
        }

        evidencePort.saveFailures(command, failures)
        saveCompleteSnapshotIfEligible(command, targetNotice, states, succeeded, failures.size, excluded)
        return BidNoticeBaseAmountNormalizeResult(
            sourcePayloadId = command.sourcePayloadId,
            itemCount = command.itemCount,
            succeededItemCount = succeeded,
            failedItemCount = failures.size,
            excludedItemCount = excluded,
            targetObservation = targetObservation(command, succeeded, failures.size, excluded),
        )
    }

    private fun findNotices(items: List<BidNoticeBaseAmountNormalizeItem>): Map<BidNoticeBaseAmountNoticeKey, BidNoticeBaseAmountNotice> =
        evidencePort.findNotices(items.map { BidNoticeBaseAmountNoticeKey(it.bidNtceNo, it.bidNtceOrd) })

    /** 단건 target의 ID와 요청 공고번호·차수가 같은 활성 공고를 가리키는지 검증한다. */
    private fun findTargetNotice(command: BidNoticeBaseAmountNormalizeCommand): BidNoticeBaseAmountNotice? {
        val targetId = command.targetBidNoticeId ?: return null
        val notice = evidencePort.findNotice(targetId) ?: return null
        if (notice.key.bidNtceNo != command.requestedBidNtceNo || notice.key.bidNtceOrd != command.requestedBidNtceOrd) {
            invariantError("단건 재확인 대상 ID와 요청 공고번호·차수가 일치하지 않습니다. bidNoticeId=$targetId")
        }
        return notice
    }

    /** 공식 값과 A값의 동일 version 충돌을 합쳐 최종 항목 처리 결정을 만든다. */
    private fun decide(
        command: BidNoticeBaseAmountNormalizeCommand,
        item: BidNoticeBaseAmountNormalizeItem,
        officialValue: BidNoticeBaseAmountOfficialValue?,
        aValue: BidNoticeAValueState,
        components: Map<BidNoticeAValueComponentKey, BidNoticeAValueComponentState>,
    ): NormalizeDecision {
        val baseConflict =
            item.baseAmountSnapshot?.let { snapshot ->
                officialValue?.sourceInputAt.sameInstant(snapshot.sourceInputAt) && officialValue?.matches(snapshot) == false
            } ?: false
        if (baseConflict) {
            return NormalizeDecision.Failed(
                errorCode = "BASE_AMOUNT_SOURCE_TIME_CONFLICT",
                errorField = "inptDt",
                message = "같은 기초금액 입력시각의 공식 값이 서로 다릅니다.",
            )
        }
        return when (
            val aDecision =
                aValueNormalizationService.decide(
                    sourceOperation = command.sourceOperation,
                    snapshot = item.aValueSnapshot,
                    state = aValue,
                    components = components,
                )
        ) {
            BidNoticeAValueNormalizeDecision.APPLY -> NormalizeDecision.APPLY
            BidNoticeAValueNormalizeDecision.EXCLUDED -> NormalizeDecision.EXCLUDED
            is BidNoticeAValueNormalizeDecision.Failed ->
                NormalizeDecision.Failed(aDecision.errorCode, null, aDecision.message)
        }
    }

    /** NOTICE 공식 값을 조건부 저장하고 collection state의 공개 상태를 같은 batch 값으로 갱신한다. */
    private fun applyOfficialValue(
        command: BidNoticeBaseAmountNormalizeCommand,
        item: BidNoticeBaseAmountNormalizeItem,
        currentState: BidNoticeBaseAmountCollectionState,
        officialValues: MutableMap<Long, BidNoticeBaseAmountOfficialValue>,
    ): BidNoticeBaseAmountCollectionState {
        val snapshot = item.baseAmountSnapshot ?: return currentState
        val bidNoticeId = currentState.bidNoticeId
        val outcome =
            officialValuePort.saveNoticeValue(
                command =
                    BidNoticeBaseAmountOfficialValueSaveCommand(
                        bidNoticeId = bidNoticeId,
                        sourcePayloadId = command.sourcePayloadId,
                        snapshot = snapshot,
                        savedAt = command.normalizedAt,
                    ),
                current = officialValues[bidNoticeId],
            )
        officialValues[bidNoticeId] = outcome.value
        collectionStatePort.markPublished(currentState.id, command.normalizedAt)
        return currentState.copy(
            publicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            recheckEndedAt = null,
            recheckEndReason = null,
        )
    }

    /** 정상 항목 또는 정상 0건 관찰 뒤 원천 operation에 해당하는 lifecycle을 전진시킨다. */
    private fun advanceSuccessfulLifecycle(
        command: BidNoticeBaseAmountNormalizeCommand,
        notice: BidNoticeBaseAmountNotice,
        states: MutableMap<Long, BidNoticeBaseAmountCollectionState>,
        aValues: MutableMap<Long, BidNoticeAValueState>,
    ) {
        if (command.sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) {
            advanceCollectionLifecycle(command, notice, states, aValues)
        }
        advanceAValueLifecycle(command, notice, aValues)
    }

    /** 기초금액 collection lifecycle을 저장하고 기한 종료 시 대기 중 A 상태도 함께 종료한다. */
    private fun advanceCollectionLifecycle(
        command: BidNoticeBaseAmountNormalizeCommand,
        notice: BidNoticeBaseAmountNotice,
        states: MutableMap<Long, BidNoticeBaseAmountCollectionState>,
        aValues: MutableMap<Long, BidNoticeAValueState>,
    ) {
        val current = required(states[notice.id], "공고 기초금액 collection state가 없습니다. bidNoticeId=${notice.id}")
        val decision = BidNoticeBaseAmountLifecyclePolicy.advanceCollectionState(current, command.checkedAt, notice.bidEndDate)
        decision.state?.let { state ->
            collectionStatePort.saveLifecycle(state.toSaveCommand(command.normalizedAt))
            states[notice.id] = state
        }
        if (decision.exhaustWaitingAValue) {
            val currentA = required(aValues[notice.id], "공고 A state가 없습니다. bidNoticeId=${notice.id}")
            BidNoticeBaseAmountLifecyclePolicy.exhaustWaitingAValue(currentA, command.checkedAt)?.let { exhausted ->
                aValueStatePort.saveState(BidNoticeAValueStateSaveCommand(exhausted, command.normalizedAt))
                aValues[notice.id] = exhausted
            }
        }
    }

    /** 현재 A 상태에 재확인 정책을 적용하고 변경된 경우에만 저장한다. */
    private fun advanceAValueLifecycle(
        command: BidNoticeBaseAmountNormalizeCommand,
        notice: BidNoticeBaseAmountNotice,
        aValues: MutableMap<Long, BidNoticeAValueState>,
    ) {
        val current = required(aValues[notice.id], "공고 A state가 없습니다. bidNoticeId=${notice.id}")
        BidNoticeBaseAmountLifecyclePolicy.advanceAValueState(current, command.checkedAt, notice.bidEndDate)?.let { state ->
            aValueStatePort.saveState(BidNoticeAValueStateSaveCommand(state, command.normalizedAt))
            aValues[notice.id] = state
        }
    }

    /** 실패 없는 완전 단건 1건·0건 응답만 complete snapshot 저장 대상으로 제한한다. */
    private fun saveCompleteSnapshotIfEligible(
        command: BidNoticeBaseAmountNormalizeCommand,
        targetNotice: BidNoticeBaseAmountNotice?,
        states: Map<Long, BidNoticeBaseAmountCollectionState>,
        succeededItemCount: Int,
        failedItemCount: Int,
        excludedItemCount: Int,
    ) {
        if (
            command.sourceOperation != BidNoticeBaseAmountSourceOperation.BASE_AMOUNT ||
            command.requestScope != BidNoticeBaseAmountRequestScope.BID_NOTICE ||
            failedItemCount != 0
        ) {
            return
        }
        val completeSingle = command.itemCount == 1 && succeededItemCount == 1 && excludedItemCount == 0
        val completeZero = command.itemCount == 0 && succeededItemCount == 0 && excludedItemCount == 0
        if (!completeSingle && !completeZero) return
        val notice = required(targetNotice, "완전 단건 snapshot 대상 공고를 찾을 수 없습니다.")
        val state = required(states[notice.id], "완전 단건 snapshot collection state가 없습니다. bidNoticeId=${notice.id}")
        collectionStatePort.saveCompleteSnapshot(
            BidNoticeBaseAmountCompleteSnapshotSaveCommand(
                stateId = state.id,
                sourcePayloadId = command.sourcePayloadId,
                sourcePayloadFetchedAt = command.sourcePayloadFetchedAt,
                updatedAt = command.normalizedAt,
            ),
        )
    }

    /** 단건 요청의 성공·정상 0건·실패를 처리 건수로 판정하고 WINDOW는 제외한다. */
    private fun targetObservation(
        command: BidNoticeBaseAmountNormalizeCommand,
        succeededItemCount: Int,
        failedItemCount: Int,
        excludedItemCount: Int,
    ): BidNoticeBaseAmountTargetObservation =
        when {
            command.requestScope == BidNoticeBaseAmountRequestScope.WINDOW -> BidNoticeBaseAmountTargetObservation.NOT_APPLICABLE
            succeededItemCount > 0 -> BidNoticeBaseAmountTargetObservation.SUCCESS
            failedItemCount == 0 && excludedItemCount == command.itemCount -> BidNoticeBaseAmountTargetObservation.NO_DATA
            else -> BidNoticeBaseAmountTargetObservation.FAILURE
        }

    /** domain collection state를 persistence lifecycle 저장 명령으로 변환한다. */
    private fun BidNoticeBaseAmountCollectionState.toSaveCommand(
        updatedAt: OffsetDateTime,
    ): BidNoticeBaseAmountCollectionLifecycleSaveCommand =
        BidNoticeBaseAmountCollectionLifecycleSaveCommand(
            stateId = id,
            publicationStatus = publicationStatus,
            lastCheckedAt = lastCheckedAt,
            nextCheckAt = nextCheckAt,
            recheckEndedAt = recheckEndedAt,
            recheckEndReason = recheckEndReason,
            updatedAt = updatedAt,
        )

    /** 동일 sourceInputAt 충돌 검사를 위해 공식 값의 모든 업무 필드를 snapshot과 비교한다. */
    private fun BidNoticeBaseAmountOfficialValue.matches(snapshot: BidNoticeBaseAmountSnapshot): Boolean =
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

    /** 현재 입력 항목의 식별자와 원문을 보존한 영구 실패 값을 만든다. */
    private fun BidNoticeBaseAmountNormalizeItem.failure(
        errorCode: String,
        errorField: String?,
        message: String,
    ) = BidNoticeBaseAmountNormalizeFailure(itemIndex, bidNtceNo, bidNtceOrd, errorCode, errorField, message, rawItemJson)

    /** offset 표현이 달라도 같은 절대 시각이면 동일한 version으로 취급한다. */
    private fun OffsetDateTime?.sameInstant(other: OffsetDateTime?): Boolean =
        when {
            this == null && other == null -> true
            this == null || other == null -> false
            else -> isEqual(other)
        }

    /** scale 차이를 무시하고 decimal 업무 값이 수치상 같은지 비교한다. */
    private fun BigDecimal?.sameNumber(other: BigDecimal?): Boolean =
        when {
            this == null && other == null -> true
            this == null || other == null -> false
            else -> compareTo(other) == 0
        }

    /** application orchestration에 필수인 값을 검증한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: invariantError(message)

    /** application 불변식 위반을 내부 오류 계약으로 통일한다. */
    private fun invariantError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private sealed interface NormalizeDecision {
        data object APPLY : NormalizeDecision

        data object EXCLUDED : NormalizeDecision

        data class Failed(
            val errorCode: String,
            val errorField: String?,
            val message: String,
        ) : NormalizeDecision
    }
}
