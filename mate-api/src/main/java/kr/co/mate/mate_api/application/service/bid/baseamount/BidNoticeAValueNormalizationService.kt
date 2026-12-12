package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentValue
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueStateSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentKey
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentFreshnessDecision
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentFreshnessPolicy
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentVersion
import org.springframework.stereotype.Service
import java.time.OffsetDateTime

/** A 적용 가능성·출처 freshness·구성항목 정책을 application 계층에서 판정하고 저장 명령으로 변환한다. */
@Service
class BidNoticeAValueNormalizationService(
    private val aValueStatePort: BidNoticeAValueStatePort,
) {
    /** 현재 A 상태와 구성항목 version을 기준으로 항목의 적용·제외·영구 실패를 판정한다. */
    fun decide(
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        snapshot: BidNoticeAValueSnapshot?,
        state: BidNoticeAValueState,
        components: Map<BidNoticeAValueComponentKey, BidNoticeAValueComponentState>,
    ): BidNoticeAValueNormalizeDecision {
        snapshot ?: return BidNoticeAValueNormalizeDecision.APPLY
        if (sourceOperation == BidNoticeBaseAmountSourceOperation.A_VALUE) {
            when (state.acquisitionStatus) {
                BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE -> return BidNoticeAValueNormalizeDecision.EXCLUDED
                BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT ->
                    return failure("A_VALUE_BEFORE_BASE_AMOUNT", "기초금액 확인 전에 A 전용 복구 결과를 적용할 수 없습니다.")

                BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN ->
                    return failure("A_VALUE_APPLICABILITY_UNKNOWN", "A 적용 여부를 확인하기 전에 A 전용 복구 결과를 적용할 수 없습니다.")

                BidNoticeAValueAcquisitionStatus.RECHECK_EXHAUSTED ->
                    if (state.isApplicable != true) {
                        return failure("A_VALUE_NOT_APPLICABLE", "A 적용 공고가 아닌 종료 상태에는 A 전용 결과를 적용할 수 없습니다.")
                    }

                else -> Unit
            }
        }

        val existingAt = state.sourceAt(sourceOperation)
        val existingFingerprint = state.sourceFingerprint(sourceOperation)
        val resolvesUnknown =
            state.acquisitionStatus == BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN && snapshot.isApplicable != null
        if (
            existingAt.sameInstant(snapshot.sourceAt) &&
            existingFingerprint != null &&
            existingFingerprint != snapshot.fingerprint &&
            !resolvesUnknown
        ) {
            return failure("A_VALUE_SOURCE_TIME_CONFLICT", "같은 A 정보 출처와 시각의 공식 값이 서로 다릅니다.")
        }
        val componentConflict =
            snapshot.components.any { component ->
                val key = BidNoticeAValueComponentKey(state.id, component.definitionId)
                componentDecision(components[key], component.toVersion(sourceOperation, snapshot.sourceAt)) ==
                    BidNoticeAValueComponentFreshnessDecision.CONFLICT
            }
        return if (componentConflict) {
            failure("A_VALUE_COMPONENT_SOURCE_TIME_CONFLICT", "같은 A 구성항목 출처와 시각의 공식 값이 서로 다릅니다.")
        } else {
            BidNoticeAValueNormalizeDecision.APPLY
        }
    }

    /** APPLY로 판정된 A snapshot을 저장하고 같은 batch의 다음 항목이 사용할 최신 상태를 반환한다. */
    fun apply(
        sourcePayloadId: Long,
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        sourceItemIndex: Int,
        snapshot: BidNoticeAValueSnapshot?,
        current: BidNoticeAValueState,
        components: MutableMap<BidNoticeAValueComponentKey, BidNoticeAValueComponentState>,
        savedAt: OffsetDateTime,
    ): BidNoticeAValueState {
        snapshot ?: return current
        if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT && snapshot.isApplicable == null) {
            return applyUnknown(sourcePayloadId, snapshot, current, savedAt)
        }
        val currentAt = current.sourceAt(sourceOperation)
        val resolvesUnknown =
            current.acquisitionStatus == BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN && snapshot.isApplicable != null
        if (currentAt != null && snapshot.sourceAt.isBefore(currentAt)) return current
        if (currentAt.sameInstant(snapshot.sourceAt) && !resolvesUnknown) return current

        if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT && snapshot.isApplicable == false) {
            aValueStatePort.deleteComponents(current.id)
            components.keys.removeIf { it.aValueId == current.id }
            return current
                .copy(
                    acquisitionStatus = BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE,
                    isApplicable = false,
                    lastBaseAmountSourceAt = snapshot.sourceAt,
                    lastBaseAmountSourceFingerprint = snapshot.fingerprint,
                    lastBaseAmountSourcePayloadId = sourcePayloadId,
                    lastSourcePayloadId = sourcePayloadId,
                ).savedAt(savedAt)
        }

        snapshot.components.forEach { component ->
            val key = BidNoticeAValueComponentKey(current.id, component.definitionId)
            val incoming = component.toVersion(sourceOperation, snapshot.sourceAt)
            if (componentDecision(components[key], incoming) == BidNoticeAValueComponentFreshnessDecision.APPLY) {
                aValueStatePort.upsertComponent(
                    BidNoticeAValueComponentSaveCommand(
                        aValueId = current.id,
                        component = component,
                        sourcePayloadId = sourcePayloadId,
                        sourceOperation = sourceOperation,
                        sourceAt = snapshot.sourceAt,
                        sourceItemIndex = sourceItemIndex,
                        savedAt = savedAt,
                    ),
                )
                components[key] = BidNoticeAValueComponentState(key, incoming)
            }
        }
        val storedExpectedCount =
            snapshot.expectedDefinitionIds.count { definitionId ->
                BidNoticeAValueComponentKey(current.id, definitionId) in components
            }
        val status =
            if (
                (snapshot.isComplete && storedExpectedCount >= snapshot.expectedDefinitionIds.size) ||
                current.acquisitionStatus == BidNoticeAValueAcquisitionStatus.PUBLISHED
            ) {
                BidNoticeAValueAcquisitionStatus.PUBLISHED
            } else {
                BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED
            }
        val sourced =
            current
                .copy(
                    acquisitionStatus = status,
                    isApplicable = true,
                    lastSourcePayloadId = sourcePayloadId,
                    recheckEndedAt = null,
                    recheckEndReason = null,
                ).withSource(sourceOperation, snapshot, sourcePayloadId)
        return sourced.savedAt(savedAt)
    }

    /** 적용 여부를 알 수 없는 BASE_AMOUNT 응답이 허용된 선행 상태를 최신 version으로 전진시킨다. */
    private fun applyUnknown(
        sourcePayloadId: Long,
        snapshot: BidNoticeAValueSnapshot,
        current: BidNoticeAValueState,
        savedAt: OffsetDateTime,
    ): BidNoticeAValueState {
        if (current.lastBaseAmountSourceAt != null && !snapshot.sourceAt.isAfter(current.lastBaseAmountSourceAt)) return current
        val canBecomeUnknown =
            current.acquisitionStatus == BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT ||
                current.acquisitionStatus == BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN ||
                (current.acquisitionStatus == BidNoticeAValueAcquisitionStatus.RECHECK_EXHAUSTED && current.isApplicable == null)
        if (!canBecomeUnknown) return current
        return current
            .copy(
                acquisitionStatus = BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN,
                isApplicable = null,
                lastBaseAmountSourceAt = snapshot.sourceAt,
                lastBaseAmountSourceFingerprint = snapshot.fingerprint,
                lastBaseAmountSourcePayloadId = sourcePayloadId,
                lastSourcePayloadId = sourcePayloadId,
                recheckEndedAt = null,
                recheckEndReason = null,
            ).savedAt(savedAt)
    }

    /** 변경된 A 상태를 저장하고 같은 객체를 batch의 최신 상태로 반환한다. */
    private fun BidNoticeAValueState.savedAt(savedAt: OffsetDateTime): BidNoticeAValueState =
        also { aValueStatePort.saveState(BidNoticeAValueStateSaveCommand(it, savedAt)) }

    /** 원천 operation에 해당하는 A 출처 version 필드만 갱신한다. */
    private fun BidNoticeAValueState.withSource(
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        snapshot: BidNoticeAValueSnapshot,
        sourcePayloadId: Long,
    ): BidNoticeAValueState =
        if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) {
            copy(
                lastBaseAmountSourceAt = snapshot.sourceAt,
                lastBaseAmountSourceFingerprint = snapshot.fingerprint,
                lastBaseAmountSourcePayloadId = sourcePayloadId,
            )
        } else {
            copy(
                lastAValueFetchedAt = snapshot.sourceAt,
                lastAValueSourceFingerprint = snapshot.fingerprint,
                lastAValueSourcePayloadId = sourcePayloadId,
                aValueOpenedAt = snapshot.openedAt,
            )
        }

    /** 원천 operation에 해당하는 현재 출처 시각을 선택한다. */
    private fun BidNoticeAValueState.sourceAt(sourceOperation: BidNoticeBaseAmountSourceOperation): OffsetDateTime? =
        if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) lastBaseAmountSourceAt else lastAValueFetchedAt

    /** 원천 operation에 해당하는 현재 fingerprint를 선택한다. */
    private fun BidNoticeAValueState.sourceFingerprint(sourceOperation: BidNoticeBaseAmountSourceOperation): String? =
        if (sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) {
            lastBaseAmountSourceFingerprint
        } else {
            lastAValueSourceFingerprint
        }

    /** 입력 구성항목을 공통 freshness policy가 비교하는 version으로 변환한다. */
    private fun BidNoticeAValueComponentValue.toVersion(
        sourceOperation: BidNoticeBaseAmountSourceOperation,
        sourceAt: OffsetDateTime,
    ) = BidNoticeAValueComponentVersion(sourceOperation, sourceAt, amount, included, sourceFlagValue)

    /** 저장된 구성항목과 입력 version의 적용·유지·충돌을 판정한다. */
    private fun componentDecision(
        existing: BidNoticeAValueComponentState?,
        incoming: BidNoticeAValueComponentVersion,
    ) = BidNoticeAValueComponentFreshnessPolicy.decide(existing?.version, incoming)

    /** A policy 실패를 item 영구 실패 결정으로 변환한다. */
    private fun failure(
        errorCode: String,
        message: String,
    ) = BidNoticeAValueNormalizeDecision.Failed(errorCode, message)

    /** offset 표현이 달라도 같은 절대 시각이면 동일한 version으로 취급한다. */
    private fun OffsetDateTime?.sameInstant(other: OffsetDateTime?): Boolean =
        when {
            this == null && other == null -> true
            this == null || other == null -> false
            else -> isEqual(other)
        }
}

/** A값 normalization 단계의 적용·제외·영구 실패 판정이다. */
sealed interface BidNoticeAValueNormalizeDecision {
    data object APPLY : BidNoticeAValueNormalizeDecision

    data object EXCLUDED : BidNoticeAValueNormalizeDecision

    data class Failed(
        val errorCode: String,
        val message: String,
    ) : BidNoticeAValueNormalizeDecision
}
