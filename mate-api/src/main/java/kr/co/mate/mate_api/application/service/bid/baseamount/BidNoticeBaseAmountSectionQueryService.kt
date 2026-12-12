package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSectionResult
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSectionQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSectionReadModel
import kr.co.mate.mate_api.application.service.bid.BidNoticeSectionCollectionPolicy
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassification
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelection
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionQuery
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 분류 selection과 기초금액 section을 하나의 일관된 read snapshot에서 조립한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidNoticeBaseAmountSectionQueryService(
    private val selectionResolver: BidNoticeClassificationSelectionResolver,
    private val queryPort: BidNoticeBaseAmountSectionQueryPort,
) : BidNoticeBaseAmountSectionQueryUseCase {
    /** 공고 유형과 optional 분류를 확정한 뒤 값·availability·수집 상태를 결합한다. */
    override fun get(query: BidNoticeBaseAmountSectionQuery): BidNoticeBaseAmountSectionResult {
        val selection =
            selectionResolver.resolve(
                BidNoticeClassificationSelectionQuery(query.bidNoticeId, query.bidClsfcNo),
            )
        val readModel =
            queryPort.findByBidNoticeId(query.bidNoticeId)
                ?: consistencyError("활성 공고의 기초금액 collection state가 없습니다. id=${query.bidNoticeId}")
        if (readModel.bidNoticeId != selection.bidNoticeId) {
            consistencyError("기초금액 section 공고 ID가 selection과 일치하지 않습니다.")
        }
        val values =
            BidNoticeBaseAmountSectionValuePolicy.index(
                selection.businessType,
                readModel.collectionState,
                readModel.values,
            )
        return selection.toResult(query.bidClsfcNo, readModel, values)
    }

    private fun BidNoticeClassificationSelection.toResult(
        requestedBidClsfcNo: String?,
        readModel: BidNoticeBaseAmountSectionReadModel,
        values: Map<BidNoticeBaseAmountSectionValueKey, BidNoticeBaseAmountSectionReadModel.Value>,
    ): BidNoticeBaseAmountSectionResult {
        val lastCompleteSnapshotAt = readModel.collectionState.lastCompleteSnapshotAt
        val (scope, catalogAvailability, items) =
            when (this) {
                is BidNoticeClassificationSelection.Notice -> {
                    val value = values[BidNoticeBaseAmountSectionValueKey.notice()]
                    Triple(
                        BidNoticeBaseAmountScope.NOTICE,
                        BidNoticeValueAvailability.NOT_APPLICABLE,
                        listOf(noticeItem(value, lastCompleteSnapshotAt)),
                    )
                }
                is BidNoticeClassificationSelection.AllClassifications ->
                    Triple(
                        BidNoticeBaseAmountScope.CLASSIFICATION,
                        BidNoticeBaseAmountAvailabilityPolicy.catalog(classifications.isNotEmpty(), lastCompleteSnapshotAt),
                        classifications.map { classificationItem(it, values, lastCompleteSnapshotAt) },
                    )
                is BidNoticeClassificationSelection.SelectedClassification ->
                    Triple(
                        BidNoticeBaseAmountScope.CLASSIFICATION,
                        BidNoticeValueAvailability.PROVIDED,
                        listOf(classificationItem(classification, values, lastCompleteSnapshotAt)),
                    )
            }
        return BidNoticeBaseAmountSectionResult(
            bidNoticeId = bidNoticeId,
            businessType = businessType,
            scope = scope,
            requestedBidClsfcNo = requestedBidClsfcNo,
            publicationStatus = readModel.collectionState.publicationStatus,
            classificationCatalogAvailability = catalogAvailability,
            lastCompleteSnapshotAt = lastCompleteSnapshotAt,
            sectionCollectionState = BidNoticeSectionCollectionPolicy.project(readModel.collectionFacts),
            items = items,
        )
    }

    private fun noticeItem(
        value: BidNoticeBaseAmountSectionReadModel.Value?,
        lastCompleteSnapshotAt: OffsetDateTime?,
    ): BidNoticeBaseAmountSectionResult.Item =
        value.toItem(
            bidClsfcNo = null,
            observedAt = null,
            availability = BidNoticeBaseAmountAvailabilityPolicy.notice(value != null, lastCompleteSnapshotAt),
        )

    private fun classificationItem(
        classification: BidNoticeClassification,
        values: Map<BidNoticeBaseAmountSectionValueKey, BidNoticeBaseAmountSectionReadModel.Value>,
        lastCompleteSnapshotAt: OffsetDateTime?,
    ): BidNoticeBaseAmountSectionResult.Item {
        val value = values[BidNoticeBaseAmountSectionValueKey.classification(classification.bidClsfcNo)]
        return value.toItem(
            bidClsfcNo = classification.bidClsfcNo,
            observedAt = classification.observedAt,
            availability =
                BidNoticeBaseAmountAvailabilityPolicy.classification(
                    value != null,
                    lastCompleteSnapshotAt,
                    classification.observedAt,
                ),
        )
    }

    private fun BidNoticeBaseAmountSectionReadModel.Value?.toItem(
        bidClsfcNo: String?,
        observedAt: OffsetDateTime?,
        availability: BidNoticeValueAvailability,
    ) = BidNoticeBaseAmountSectionResult.Item(
        bidClsfcNo = bidClsfcNo,
        observedAt = observedAt,
        availability = availability,
        baseAmount = this?.baseAmount,
        evaluationBaseAmount = this?.evaluationBaseAmount,
        pureConstructionCost = this?.pureConstructionCost,
        availableAmount = this?.availableAmount,
        baseAmountOpenedAt = this?.baseAmountOpenedAt,
        sourceInputAt = this?.sourceInputAt,
        reservePriceRangeBeginRate = this?.reservePriceRangeBeginRate,
        reservePriceRangeEndRate = this?.reservePriceRangeEndRate,
        difficultyCoefficient = this?.difficultyCoefficient,
        otherGeneralExpenseBaseRate = this?.otherGeneralExpenseBaseRate,
        generalManagementBaseRate = this?.generalManagementBaseRate,
        profitBaseRate = this?.profitBaseRate,
        laborCostBaseRate = this?.laborCostBaseRate,
        environmentConservationCost = this?.environmentConservationCost,
        subcontractPaymentGuaranteeFee = this?.subcontractPaymentGuaranteeFee,
        remark1 = this?.remark1,
        remark2 = this?.remark2,
    )

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
