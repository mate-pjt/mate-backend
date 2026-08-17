package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueStateSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentKey
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueState
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentVersion
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeAValueComponentsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeAValuesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** A state와 구성항목 row의 고정 순서 잠금·mapping·영향 건수 검산을 담당한다. */
@Repository
class BidNoticeAValueStatePersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeAValueStatePort {
    /** 공고 ID 순서로 A state를 잠그고 누락된 대상이 없는지 검산한다. */
    override fun lockAll(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeAValueState> {
        val orderedIds = bidNoticeIds.distinct().sorted()
        if (orderedIds.isEmpty()) return emptyMap()
        val states =
            dsl
                .selectFrom(BID_NOTICE_A_VALUES)
                .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.`in`(orderedIds))
                .orderBy(BID_NOTICE_A_VALUES.BID_NOTICE_ID)
                .forUpdate()
                .fetch { it.toDomain() }
        if (states.size != orderedIds.size) {
            persistenceError("잠글 A state 수가 대상 공고 수와 일치하지 않습니다.")
        }
        return states.associateBy(BidNoticeAValueState::bidNoticeId)
    }

    /** A state 잠금 뒤 구성항목을 고정 순서로 잠그고 version domain 값으로 변환한다. */
    override fun lockComponents(aValueIds: Collection<Long>): Map<BidNoticeAValueComponentKey, BidNoticeAValueComponentState> {
        val orderedIds = aValueIds.distinct().sorted()
        if (orderedIds.isEmpty()) return emptyMap()
        return dsl
            .selectFrom(BID_NOTICE_A_VALUE_COMPONENTS)
            .where(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID.`in`(orderedIds))
            .orderBy(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID, BID_NOTICE_A_VALUE_COMPONENTS.COMPONENT_DEFINITION_ID)
            .forUpdate()
            .fetch { it.toDomain() }
            .associateBy(BidNoticeAValueComponentState::key)
    }

    /** application이 결정한 A state의 소유 필드를 한 행에 저장하고 영향 건수를 검산한다. */
    override fun saveState(command: BidNoticeAValueStateSaveCommand) {
        val state = command.state
        val affected =
            dsl
                .update(BID_NOTICE_A_VALUES)
                .set(BID_NOTICE_A_VALUES.ACQUISITION_STATUS, state.acquisitionStatus.name)
                .set(BID_NOTICE_A_VALUES.IS_APPLICABLE, state.isApplicable)
                .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_AT, state.lastBaseAmountSourceAt)
                .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_FINGERPRINT, state.lastBaseAmountSourceFingerprint)
                .set(BID_NOTICE_A_VALUES.LAST_BASE_AMOUNT_SOURCE_PAYLOAD_ID, state.lastBaseAmountSourcePayloadId)
                .set(BID_NOTICE_A_VALUES.LAST_A_VALUE_FETCHED_AT, state.lastAValueFetchedAt)
                .set(BID_NOTICE_A_VALUES.LAST_A_VALUE_SOURCE_FINGERPRINT, state.lastAValueSourceFingerprint)
                .set(BID_NOTICE_A_VALUES.LAST_A_VALUE_SOURCE_PAYLOAD_ID, state.lastAValueSourcePayloadId)
                .set(BID_NOTICE_A_VALUES.A_VALUE_OPENED_AT, state.aValueOpenedAt)
                .set(BID_NOTICE_A_VALUES.LAST_SOURCE_PAYLOAD_ID, state.lastSourcePayloadId)
                .set(BID_NOTICE_A_VALUES.LAST_CHECKED_AT, state.lastCheckedAt)
                .set(BID_NOTICE_A_VALUES.NEXT_CHECK_AT, state.nextCheckAt)
                .set(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT, state.recheckEndedAt)
                .set(BID_NOTICE_A_VALUES.RECHECK_END_REASON, state.recheckEndReason)
                .set(BID_NOTICE_A_VALUES.UPDATED_AT, command.updatedAt)
                .where(BID_NOTICE_A_VALUES.ID.eq(state.id))
                .execute()
        if (affected != 1) persistenceError("A state를 저장할 수 없습니다. stateId=${state.id}, affected=$affected")
    }

    /** NOT_APPLICABLE 전환에 따라 더 이상 유효하지 않은 구성항목을 제거한다. */
    override fun deleteComponents(aValueId: Long) {
        dsl
            .deleteFrom(BID_NOTICE_A_VALUE_COMPONENTS)
            .where(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID.eq(aValueId))
            .execute()
    }

    /** 적용이 승인된 구성항목을 identity 기준으로 upsert하고 단건 영향 건수를 검산한다. */
    override fun upsertComponent(command: BidNoticeAValueComponentSaveCommand) {
        val affected =
            dsl
                .insertInto(BID_NOTICE_A_VALUE_COMPONENTS)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID, command.aValueId)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.COMPONENT_DEFINITION_ID, command.component.definitionId)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.AMOUNT, command.component.amount)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.INCLUDED, command.component.included)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_FLAG_VALUE, command.component.sourceFlagValue)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_OPERATION, command.sourceOperation.name)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_AT, command.sourceAt)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_ITEM_INDEX, command.sourceItemIndex)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.CREATED_AT, command.savedAt)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.UPDATED_AT, command.savedAt)
                .onConflict(BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID, BID_NOTICE_A_VALUE_COMPONENTS.COMPONENT_DEFINITION_ID)
                .doUpdate()
                .set(BID_NOTICE_A_VALUE_COMPONENTS.AMOUNT, command.component.amount)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.INCLUDED, command.component.included)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_FLAG_VALUE, command.component.sourceFlagValue)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_OPERATION, command.sourceOperation.name)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_AT, command.sourceAt)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.SOURCE_ITEM_INDEX, command.sourceItemIndex)
                .set(BID_NOTICE_A_VALUE_COMPONENTS.UPDATED_AT, command.savedAt)
                .execute()
        if (affected != 1) {
            persistenceError(
                "A 구성항목을 저장할 수 없습니다. aValueId=${command.aValueId}, " +
                    "definitionId=${command.component.definitionId}, affected=$affected",
            )
        }
    }

    /** A state record를 application 정책이 사용하는 domain 상태로 변환한다. */
    private fun BidNoticeAValuesRecord.toDomain(): BidNoticeAValueState =
        BidNoticeAValueState(
            id = required(id, "A state ID가 없습니다."),
            bidNoticeId = required(bidNoticeId, "A state 공고 ID가 없습니다."),
            acquisitionStatus = acquisitionStatus.toEnum("A 획득 상태가 올바르지 않습니다."),
            isApplicable = isApplicable,
            lastBaseAmountSourceAt = lastBaseAmountSourceAt,
            lastBaseAmountSourceFingerprint = lastBaseAmountSourceFingerprint,
            lastBaseAmountSourcePayloadId = lastBaseAmountSourcePayloadId,
            lastAValueFetchedAt = lastAValueFetchedAt,
            lastAValueSourceFingerprint = lastAValueSourceFingerprint,
            lastAValueSourcePayloadId = lastAValueSourcePayloadId,
            aValueOpenedAt = aValueOpenedAt,
            lastSourcePayloadId = lastSourcePayloadId,
            lastCheckedAt = lastCheckedAt,
            nextCheckAt = nextCheckAt,
            recheckEndedAt = recheckEndedAt,
            recheckEndReason = recheckEndReason,
        )

    /** A 구성항목 record의 식별자와 freshness version을 domain 상태로 변환한다. */
    private fun BidNoticeAValueComponentsRecord.toDomain(): BidNoticeAValueComponentState {
        val key =
            BidNoticeAValueComponentKey(
                aValueId = required(aValueId, "A 구성항목 A state ID가 없습니다."),
                componentDefinitionId = required(componentDefinitionId, "A 구성항목 정의 ID가 없습니다."),
            )
        return BidNoticeAValueComponentState(
            key = key,
            version =
                BidNoticeAValueComponentVersion(
                    sourceOperation = sourceOperation.toEnum("A 구성항목 출처가 올바르지 않습니다."),
                    sourceAt = required(sourceAt, "A 구성항목 출처 시각이 없습니다."),
                    amount = amount,
                    included = required(included, "A 구성항목 포함 여부가 없습니다."),
                    sourceFlagValue = sourceFlagValue,
                ),
        )
    }

    /** DB enum 문자열을 복원하고 알 수 없는 값은 persistence 불변식 위반으로 처리한다. */
    private inline fun <reified T : Enum<T>> String?.toEnum(message: String): T =
        try {
            enumValueOf(required(this, message))
        } catch (exception: IllegalArgumentException) {
            persistenceError(message)
        }

    /** persistence mapping에 필수인 값을 검증한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** persistence 불변식 위반을 내부 오류 계약으로 통일한다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
