package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountOfficialValuePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountOfficialValueSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountOfficialValueSaveOutcome
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountOfficialValueSaveResult
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountIdentity
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountOfficialValue
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeBaseAmountsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** NOTICE scope 공식 값 row의 조회·잠금·조건부 저장과 domain mapping을 담당한다. */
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

    /** 공고 ID 순서로 기존 NOTICE 공식 값을 잠그고 domain 값으로 반환한다. */
    override fun lockNoticeValues(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeBaseAmountOfficialValue> {
        val orderedIds = bidNoticeIds.distinct().sorted()
        if (orderedIds.isEmpty()) return emptyMap()
        return dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNTS)
            .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.`in`(orderedIds))
            .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq(BidNoticeBaseAmountScope.NOTICE.name))
            .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID)
            .forUpdate()
            .fetch { it.toDomain() }
            .associateBy(BidNoticeBaseAmountOfficialValue::bidNoticeId)
    }

    /** 잠근 현재 값과 sourceInputAt을 비교해 insert·update·unchanged를 수행한다. */
    override fun saveNoticeValue(
        command: BidNoticeBaseAmountOfficialValueSaveCommand,
        current: BidNoticeBaseAmountOfficialValue?,
    ): BidNoticeBaseAmountOfficialValueSaveOutcome {
        if (current == null) {
            val record =
                dsl.newRecord(BID_NOTICE_BASE_AMOUNTS).apply {
                    bidNoticeId = command.bidNoticeId
                    scope = BidNoticeBaseAmountScope.NOTICE.name
                    bidClassificationNo = null
                    createdAt = command.savedAt
                    updatedAt = command.savedAt
                    applySnapshot(command)
                }
            val inserted =
                dsl
                    .insertInto(BID_NOTICE_BASE_AMOUNTS)
                    .set(record)
                    .returning()
                    .fetchOne()
                    ?: persistenceError("NOTICE 공식 값을 생성할 수 없습니다. bidNoticeId=${command.bidNoticeId}")
            return BidNoticeBaseAmountOfficialValueSaveOutcome(
                result = BidNoticeBaseAmountOfficialValueSaveResult.INSERTED,
                value = inserted.toDomain(),
            )
        }
        if (!command.snapshot.sourceInputAt.isAfter(current.sourceInputAt)) {
            return BidNoticeBaseAmountOfficialValueSaveOutcome(
                result = BidNoticeBaseAmountOfficialValueSaveResult.UNCHANGED,
                value = current,
            )
        }
        val record =
            dsl.newRecord(BID_NOTICE_BASE_AMOUNTS).apply {
                id = current.id
                applySnapshot(command)
            }
        val affected =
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
                .set(BID_NOTICE_BASE_AMOUNTS.UPDATED_AT, command.savedAt)
                .where(BID_NOTICE_BASE_AMOUNTS.ID.eq(current.id))
                .execute()
        if (affected != 1) persistenceError("NOTICE 공식 값을 갱신할 수 없습니다. bidNoticeId=${command.bidNoticeId}")
        return BidNoticeBaseAmountOfficialValueSaveOutcome(
            result = BidNoticeBaseAmountOfficialValueSaveResult.UPDATED,
            value = current.updatedBy(command),
        )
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

    /** NOTICE 공식 값 record를 domain 값으로 변환한다. */
    private fun BidNoticeBaseAmountsRecord.toDomain(): BidNoticeBaseAmountOfficialValue =
        BidNoticeBaseAmountOfficialValue(
            id = required(id, "NOTICE 공식 값 ID가 없습니다."),
            bidNoticeId = required(bidNoticeId, "NOTICE 공식 값 공고 ID가 없습니다."),
            identity = BidNoticeBaseAmountIdentity.notice(),
            baseAmount = required(baseAmount, "NOTICE 기초금액이 없습니다."),
            evaluationBaseAmount = evaluationBaseAmount,
            pureConstructionCost = pureConstructionCost,
            availableAmount = availableAmount,
            baseAmountOpenedAt = baseAmountOpenedAt,
            sourceInputAt = required(sourceInputAt, "NOTICE 공식 값 입력시각이 없습니다."),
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
            sourcePayloadId = required(sourcePayloadId, "NOTICE 공식 값 source payload ID가 없습니다."),
        )

    /** 같은 batch의 후속 항목 판정에 사용할 갱신된 domain 값을 만든다. */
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
