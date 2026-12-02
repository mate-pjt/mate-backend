package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountOfficialValuePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountClassificationMembershipDecision
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountClassificationReconcileCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountOfficialValueSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountOfficialValueSaveOutcome
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountOfficialValueSaveResult
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountIdentity
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountOfficialValue
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountOfficialValueKey
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** NOTICE/CLASSIFICATION 공식 값 row의 조회·잠금·저장과 soft-delete mapping을 담당한다. */
@Repository
class BidNoticeBaseAmountOfficialValuePersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountOfficialValuePort {
    /** 공고별 활성 NOTICE 공식 값을 잠금 없이 일괄 조회한다. */
    override fun findNoticeValues(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeBaseAmountOfficialValue> {
        val orderedIds = bidNoticeIds.distinct().sorted()
        if (orderedIds.isEmpty()) return emptyMap()
        return dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNTS)
            .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.`in`(orderedIds))
            .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq(BidNoticeBaseAmountScope.NOTICE.name))
            .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID)
            .fetch { it.toDomain() }
            .associateBy(BidNoticeBaseAmountOfficialValue::bidNoticeId)
    }

    /** 공고·scope·분류번호 순서로 삭제 이력을 포함한 공식 값을 잠그고 domain 값으로 반환한다. */
    override fun lockValues(bidNoticeIds: Collection<Long>): Map<BidNoticeBaseAmountOfficialValueKey, BidNoticeBaseAmountOfficialValue> {
        val orderedIds = bidNoticeIds.distinct().sorted()
        if (orderedIds.isEmpty()) return emptyMap()
        val values =
            dsl
                .selectFrom(BID_NOTICE_BASE_AMOUNTS)
                .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.`in`(orderedIds))
                .orderBy(
                    BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID,
                    BID_NOTICE_BASE_AMOUNTS.SCOPE,
                    BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO,
                ).forUpdate()
                .fetch { it.toDomain() }
        val byKey = values.associateBy { BidNoticeBaseAmountOfficialValueKey(it.bidNoticeId, it.identity) }
        if (byKey.size != values.size) persistenceError("같은 identity의 기초금액 공식 값 row가 중복됩니다.")
        return byKey
    }

    /** 값 freshness와 application이 확정한 classification membership 결정을 서로 독립적으로 적용한다. */
    override fun saveValue(
        command: BidNoticeBaseAmountOfficialValueSaveCommand,
        current: BidNoticeBaseAmountOfficialValue?,
    ): BidNoticeBaseAmountOfficialValueSaveOutcome {
        if (current == null) {
            val record =
                dsl.newRecord(BID_NOTICE_BASE_AMOUNTS).apply {
                    bidNoticeId = command.bidNoticeId
                    scope = command.identity.scope.name
                    bidClassificationNo = command.identity.bidClassificationNo
                    createdAt = command.savedAt
                    updatedAt = command.savedAt
                    deletedAt = command.initialDeletedAt()
                    applySnapshot(command)
                }
            val inserted =
                dsl
                    .insertInto(BID_NOTICE_BASE_AMOUNTS)
                    .set(record)
                    .returning()
                    .fetchOne()
                    ?: persistenceError("기초금액 공식 값을 생성할 수 없습니다. bidNoticeId=${command.bidNoticeId}")
            return BidNoticeBaseAmountOfficialValueSaveOutcome(
                result = BidNoticeBaseAmountOfficialValueSaveResult.INSERTED,
                value = inserted.toDomain(),
            )
        }
        val valueIsNewer = command.snapshot.sourceInputAt.isAfter(current.sourceInputAt)
        val activatesMembership = command.activatesMembership(current)
        if (!valueIsNewer && !activatesMembership) {
            return BidNoticeBaseAmountOfficialValueSaveOutcome(
                result = BidNoticeBaseAmountOfficialValueSaveResult.UNCHANGED,
                value = current,
            )
        }
        val affected =
            when {
                valueIsNewer -> updateValue(command, current, activatesMembership)
                activatesMembership -> activateMembership(command, current)
                else -> 0
            }
        if (affected != 1) persistenceError("기초금액 공식 값을 갱신할 수 없습니다. bidNoticeId=${command.bidNoticeId}")
        val valueUpdated = if (valueIsNewer) current.updatedBy(command) else current
        return BidNoticeBaseAmountOfficialValueSaveOutcome(
            result = BidNoticeBaseAmountOfficialValueSaveResult.UPDATED,
            value = if (activatesMembership) valueUpdated.copy(deletedAt = null) else valueUpdated,
        )
    }

    /** application이 활성화한 관찰 분류를 유지하고 미관찰 활성 분류만 같은 시각으로 soft-delete한다. */
    override fun reconcileClassifications(command: BidNoticeBaseAmountClassificationReconcileCommand) {
        val observed = command.observedIdentities.mapNotNull(BidNoticeBaseAmountIdentity::bidClassificationNo).toSet()
        val unobservedCondition =
            if (observed.isEmpty()) {
                DSL
                    .trueCondition()
            } else {
                BID_NOTICE_BASE_AMOUNTS.BID_CLASSIFICATION_NO.notIn(observed)
            }
        dsl
            .update(BID_NOTICE_BASE_AMOUNTS)
            .set(BID_NOTICE_BASE_AMOUNTS.DELETED_AT, command.reconciledAt)
            .set(BID_NOTICE_BASE_AMOUNTS.UPDATED_AT, command.reconciledAt)
            .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(command.bidNoticeId))
            .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq(BidNoticeBaseAmountScope.CLASSIFICATION.name))
            .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)
            .and(unobservedCondition)
            .execute()
    }

    /** save command의 모든 공식 값과 출처를 jOOQ record에 적용한다. */
    private fun BidNoticeBaseAmountsRecord.applySnapshot(command: BidNoticeBaseAmountOfficialValueSaveCommand) {
        baseAmount = command.snapshot.baseAmount
        evaluationBaseAmount = command.snapshot.evaluationBaseAmount
        pureConstructionCost = command.snapshot.pureConstructionCost
        availableAmount = command.snapshot.availableAmount
        baseAmountOpenedAt = command.snapshot.baseAmountOpenedAt
        sourceInputAt = command.snapshot.sourceInputAt
        reservePriceRangeBeginRate = command.snapshot.reservePriceRangeBeginRate
        reservePriceRangeEndRate = command.snapshot.reservePriceRangeEndRate
        difficultyCoefficient = command.snapshot.difficultyCoefficient
        otherGeneralExpenseBaseRate = command.snapshot.otherGeneralExpenseBaseRate
        generalManagementBaseRate = command.snapshot.generalManagementBaseRate
        profitBaseRate = command.snapshot.profitBaseRate
        laborCostBaseRate = command.snapshot.laborCostBaseRate
        environmentConservationCost = command.snapshot.environmentConservationCost
        subcontractPaymentGuaranteeFee = command.snapshot.subcontractPaymentGuaranteeFee
        remark1 = command.snapshot.remark1
        remark2 = command.snapshot.remark2
        sourcePayloadId = command.sourcePayloadId
    }

    /** application이 PRESERVE로 확정한 신규 CLASSIFICATION만 비활성으로 생성한다. */
    private fun BidNoticeBaseAmountOfficialValueSaveCommand.initialDeletedAt() =
        if (
            identity.scope == BidNoticeBaseAmountScope.CLASSIFICATION &&
            classificationMembershipDecision == BidNoticeBaseAmountClassificationMembershipDecision.PRESERVE
        ) {
            savedAt
        } else {
            null
        }

    /** application의 ACTIVATE 결정을 기존 deleted CLASSIFICATION에만 적용한다. */
    private fun BidNoticeBaseAmountOfficialValueSaveCommand.activatesMembership(current: BidNoticeBaseAmountOfficialValue): Boolean =
        identity.scope == BidNoticeBaseAmountScope.CLASSIFICATION &&
            classificationMembershipDecision == BidNoticeBaseAmountClassificationMembershipDecision.ACTIVATE &&
            current.deletedAt != null

    /** 더 최신인 공식 값 필드를 갱신하고 필요하면 같은 쿼리에서 membership을 활성화한다. */
    private fun updateValue(
        command: BidNoticeBaseAmountOfficialValueSaveCommand,
        current: BidNoticeBaseAmountOfficialValue,
        activatesMembership: Boolean,
    ): Int {
        val record =
            dsl.newRecord(BID_NOTICE_BASE_AMOUNTS).apply {
                id = current.id
                applySnapshot(command)
            }
        val update =
            dsl
                .update(BID_NOTICE_BASE_AMOUNTS)
                .set(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT, record.baseAmount)
                .set(BID_NOTICE_BASE_AMOUNTS.EVALUATION_BASE_AMOUNT, record.evaluationBaseAmount)
                .set(BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST, record.pureConstructionCost)
                .set(BID_NOTICE_BASE_AMOUNTS.AVAILABLE_AMOUNT, record.availableAmount)
                .set(BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT_OPENED_AT, record.baseAmountOpenedAt)
                .set(BID_NOTICE_BASE_AMOUNTS.SOURCE_INPUT_AT, record.sourceInputAt)
                .set(BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_BEGIN_RATE, record.reservePriceRangeBeginRate)
                .set(BID_NOTICE_BASE_AMOUNTS.RESERVE_PRICE_RANGE_END_RATE, record.reservePriceRangeEndRate)
                .set(BID_NOTICE_BASE_AMOUNTS.DIFFICULTY_COEFFICIENT, record.difficultyCoefficient)
                .set(BID_NOTICE_BASE_AMOUNTS.OTHER_GENERAL_EXPENSE_BASE_RATE, record.otherGeneralExpenseBaseRate)
                .set(BID_NOTICE_BASE_AMOUNTS.GENERAL_MANAGEMENT_BASE_RATE, record.generalManagementBaseRate)
                .set(BID_NOTICE_BASE_AMOUNTS.PROFIT_BASE_RATE, record.profitBaseRate)
                .set(BID_NOTICE_BASE_AMOUNTS.LABOR_COST_BASE_RATE, record.laborCostBaseRate)
                .set(BID_NOTICE_BASE_AMOUNTS.ENVIRONMENT_CONSERVATION_COST, record.environmentConservationCost)
                .set(BID_NOTICE_BASE_AMOUNTS.SUBCONTRACT_PAYMENT_GUARANTEE_FEE, record.subcontractPaymentGuaranteeFee)
                .set(BID_NOTICE_BASE_AMOUNTS.REMARK1, record.remark1)
                .set(BID_NOTICE_BASE_AMOUNTS.REMARK2, record.remark2)
                .set(BID_NOTICE_BASE_AMOUNTS.SOURCE_PAYLOAD_ID, record.sourcePayloadId)
        val membershipUpdate =
            if (activatesMembership) {
                update.set(BID_NOTICE_BASE_AMOUNTS.DELETED_AT, null as OffsetDateTime?)
            } else {
                update
            }
        return membershipUpdate
            .set(BID_NOTICE_BASE_AMOUNTS.UPDATED_AT, command.savedAt)
            .where(BID_NOTICE_BASE_AMOUNTS.ID.eq(current.id))
            .execute()
    }

    /** 값 freshness와 무관하게 application이 활성화한 기존 classification membership만 복원한다. */
    private fun activateMembership(
        command: BidNoticeBaseAmountOfficialValueSaveCommand,
        current: BidNoticeBaseAmountOfficialValue,
    ): Int =
        dsl
            .update(BID_NOTICE_BASE_AMOUNTS)
            .set(BID_NOTICE_BASE_AMOUNTS.DELETED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_BASE_AMOUNTS.UPDATED_AT, command.savedAt)
            .where(BID_NOTICE_BASE_AMOUNTS.ID.eq(current.id))
            .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNotNull)
            .execute()

    /** NOTICE/CLASSIFICATION 공식 값 record를 identity가 포함된 domain 값으로 변환한다. */
    private fun BidNoticeBaseAmountsRecord.toDomain(): BidNoticeBaseAmountOfficialValue =
        BidNoticeBaseAmountOfficialValue(
            id = required(id, "NOTICE 공식 값 ID가 없습니다."),
            bidNoticeId = required(bidNoticeId, "NOTICE 공식 값 공고 ID가 없습니다."),
            identity =
                when (required(scope, "공식 값 scope가 없습니다.")) {
                    BidNoticeBaseAmountScope.NOTICE.name -> BidNoticeBaseAmountIdentity.notice()
                    BidNoticeBaseAmountScope.CLASSIFICATION.name ->
                        BidNoticeBaseAmountIdentity.classification(required(bidClassificationNo, "분류별 공식 값 번호가 없습니다."))
                    else -> persistenceError("공식 값 scope가 올바르지 않습니다. scope=$scope")
                },
            baseAmount = required(baseAmount, "기초금액 공식 값이 없습니다."),
            evaluationBaseAmount = evaluationBaseAmount,
            pureConstructionCost = pureConstructionCost,
            availableAmount = availableAmount,
            baseAmountOpenedAt = baseAmountOpenedAt,
            sourceInputAt = required(sourceInputAt, "기초금액 공식 값 입력시각이 없습니다."),
            reservePriceRangeBeginRate = reservePriceRangeBeginRate,
            reservePriceRangeEndRate = reservePriceRangeEndRate,
            difficultyCoefficient = difficultyCoefficient,
            otherGeneralExpenseBaseRate = otherGeneralExpenseBaseRate,
            generalManagementBaseRate = generalManagementBaseRate,
            profitBaseRate = profitBaseRate,
            laborCostBaseRate = laborCostBaseRate,
            environmentConservationCost = environmentConservationCost,
            subcontractPaymentGuaranteeFee = subcontractPaymentGuaranteeFee,
            remark1 = remark1,
            remark2 = remark2,
            sourcePayloadId = required(sourcePayloadId, "기초금액 공식 값 source payload ID가 없습니다."),
            deletedAt = deletedAt,
        )

    /** 같은 batch의 후속 판정에 사용할 값을 만들되 기존 soft-delete 상태는 그대로 보존한다. */
    private fun BidNoticeBaseAmountOfficialValue.updatedBy(command: BidNoticeBaseAmountOfficialValueSaveCommand) =
        copy(
            baseAmount = command.snapshot.baseAmount,
            evaluationBaseAmount = command.snapshot.evaluationBaseAmount,
            pureConstructionCost = command.snapshot.pureConstructionCost,
            availableAmount = command.snapshot.availableAmount,
            baseAmountOpenedAt = command.snapshot.baseAmountOpenedAt,
            sourceInputAt = command.snapshot.sourceInputAt,
            reservePriceRangeBeginRate = command.snapshot.reservePriceRangeBeginRate,
            reservePriceRangeEndRate = command.snapshot.reservePriceRangeEndRate,
            difficultyCoefficient = command.snapshot.difficultyCoefficient,
            otherGeneralExpenseBaseRate = command.snapshot.otherGeneralExpenseBaseRate,
            generalManagementBaseRate = command.snapshot.generalManagementBaseRate,
            profitBaseRate = command.snapshot.profitBaseRate,
            laborCostBaseRate = command.snapshot.laborCostBaseRate,
            environmentConservationCost = command.snapshot.environmentConservationCost,
            subcontractPaymentGuaranteeFee = command.snapshot.subcontractPaymentGuaranteeFee,
            remark1 = command.snapshot.remark1,
            remark2 = command.snapshot.remark2,
            sourcePayloadId = command.sourcePayloadId,
        )

    /** persistence mapping에 필수인 값을 검증한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** persistence 불변식 위반을 내부 오류 계약으로 통일한다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
