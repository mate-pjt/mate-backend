package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultObservationCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultPageEvidenceCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultParticipantStageCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultReserveStageCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarProjectionCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultExecutionKey
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultNoticeKey
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultLockedTarget
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultParentNotice
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultFailingItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultFinalAwardItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultNormalizedItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningSummaryItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultParticipantItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultRebidItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultReservePriceItem
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** prepared item에 부모 ID를 결합하고 persistence 전용 command로 변환한다. */
@Component
class BidNoticeResultPersistenceCommandMapper(
    private val fingerprint: BidNoticeResultContentFingerprint,
) {
    fun noticeKeys(prepared: BidNoticeResultPagePreparationResult.Page): Set<BidNoticeResultNoticeKey> =
        prepared.items.values().mapTo(linkedSetOf()) { item -> item.noticeKey() }

    fun map(
        source: BidNoticeResultSourcePayloadRecord,
        prepared: BidNoticeResultPagePreparationResult.Page,
        target: BidNoticeResultLockedTarget?,
        parents: Map<BidNoticeResultNoticeKey, BidNoticeResultParentNotice>,
        processedAt: OffsetDateTime,
    ): BidNoticeResultResolvedPage {
        val scalar = mutableListOf<BidNoticeResultScalarProjectionCommand>()
        val participants = mutableListOf<BidNoticeResultParticipantStageCommand>()
        val reserves = mutableListOf<BidNoticeResultReserveStageCommand>()
        val failures = prepared.itemFailures.map { failure -> mapFailure(failure, target) }.toMutableList()
        prepared.items.values().forEach { item ->
            val parent = parents[item.noticeKey()]
            if (parent == null) {
                failures += missingParentFailure(item, target)
                return@forEach
            }
            if (parent.businessType != source.businessType) {
                failures += businessTypeFailure(item, target, parent)
                return@forEach
            }
            when (item) {
                is NaraBidResultOpeningSummaryItem -> scalar += opening(source, target, parent, item, processedAt)
                is NaraBidResultFinalAwardItem -> scalar += finalAward(source, target, parent, item, processedAt)
                is NaraBidResultFailingItem -> scalar += failing(source, target, parent, item, processedAt)
                is NaraBidResultRebidItem -> scalar += rebid(source, requireNotNull(target), parent, item, processedAt)
                is NaraBidResultParticipantItem -> participants += participant(source, requireNotNull(target), parent, item)
                is NaraBidResultReservePriceItem -> reserves += reserve(source, requireNotNull(target), parent, item)
            }
        }
        val succeeded = scalar.size + participants.size + reserves.size
        val observation =
            BidNoticeResultObservationCommand(
                envelopeStatus = prepared.observation.envelopeStatus,
                reportedNumOfRows = prepared.observation.numOfRows,
                reportedTotalCount = prepared.observation.totalCount,
                succeededItemCount = succeeded,
                failedItemCount = failures.size,
                excludedItemCount = prepared.observation.excludedItemCount,
            )
        return BidNoticeResultResolvedPage(
            evidence =
                BidNoticeResultPageEvidenceCommand(
                    sourcePayloadId = source.id,
                    targetId = target?.id,
                    sourceOperation = source.sourceOperation,
                    pageNo = source.pageNo,
                    observation = observation,
                    failures = failures,
                    participantRows = participants,
                    reserveRows = reserves,
                    normalizedAt = processedAt,
                ),
            scalarProjections = scalar,
            succeededItemCount = succeeded,
            failedItemCount = failures.size,
            excludedItemCount = observation.excludedItemCount,
        )
    }

    private fun opening(
        source: BidNoticeResultSourcePayloadRecord,
        target: BidNoticeResultLockedTarget?,
        parent: BidNoticeResultParentNotice,
        item: NaraBidResultOpeningSummaryItem,
        observedAt: OffsetDateTime,
    ): BidNoticeResultScalarProjectionCommand.OpeningSummary {
        val key = item.executionKey(parent.id)
        return BidNoticeResultScalarProjectionCommand.OpeningSummary(
            item.itemIndex,
            source.id,
            target?.id,
            source.sourceOperation,
            item.sourceVersionAt,
            observedAt,
            fingerprint.create(
                listOf(
                    "OPENING_SUMMARY",
                    key.values(),
                    item.openedAt,
                    item.participantCount,
                    item.openingCompanyInfo,
                    item.progress,
                    item.resultNoticeContents,
                ),
            ),
            key,
            item.openedAt,
            item.participantCount,
            item.progress,
            item.resultNoticeContents,
        )
    }

    private fun finalAward(
        source: BidNoticeResultSourcePayloadRecord,
        target: BidNoticeResultLockedTarget?,
        parent: BidNoticeResultParentNotice,
        item: NaraBidResultFinalAwardItem,
        observedAt: OffsetDateTime,
    ): BidNoticeResultScalarProjectionCommand.FinalAward {
        val key = item.executionKey(parent.id)
        val values =
            listOf(
                "FINAL_AWARD",
                key.values(),
                item.participantCount,
                item.winnerName,
                item.winnerBusinessNo,
                item.winnerCeoName,
                item.winnerAddress,
                item.winnerPhone,
                item.successfulBidAmount,
                item.successfulBidRate,
                item.openedAt,
                item.successfulBidDate,
                item.successfulBidOfficer,
            )
        return BidNoticeResultScalarProjectionCommand.FinalAward(
            source.id,
            target?.id,
            source.sourceOperation,
            item.sourceVersionAt,
            observedAt,
            fingerprint.create(values),
            key,
            item.participantCount,
            item.winnerName,
            item.winnerBusinessNo,
            item.winnerCeoName,
            item.winnerAddress,
            item.winnerPhone,
            item.successfulBidAmount,
            item.successfulBidRate,
            item.openedAt,
            item.successfulBidDate,
            item.successfulBidOfficer,
        )
    }

    private fun failing(
        source: BidNoticeResultSourcePayloadRecord,
        target: BidNoticeResultLockedTarget?,
        parent: BidNoticeResultParentNotice,
        item: NaraBidResultFailingItem,
        observedAt: OffsetDateTime,
    ): BidNoticeResultScalarProjectionCommand.Failing {
        val key = item.executionKey(parent.id)
        return BidNoticeResultScalarProjectionCommand.Failing(
            source.id,
            target?.id,
            source.sourceOperation,
            item.sourceVersionAt,
            observedAt,
            fingerprint.create(listOf("FAILING", key.values(), item.reason)),
            key,
            item.reason,
        )
    }

    private fun rebid(
        source: BidNoticeResultSourcePayloadRecord,
        target: BidNoticeResultLockedTarget,
        parent: BidNoticeResultParentNotice,
        item: NaraBidResultRebidItem,
        observedAt: OffsetDateTime,
    ): BidNoticeResultScalarProjectionCommand.Rebid {
        val previousResultId = requireNotNull(target.bidResultId) { "재입찰 target의 기존 result ID가 없습니다." }
        val key = item.executionKey(parent.id)
        return BidNoticeResultScalarProjectionCommand.Rebid(
            source.id,
            target.id,
            source.sourceOperation,
            item.sourceVersionAt,
            observedAt,
            fingerprint.create(
                listOf(
                    "REBID",
                    previousResultId,
                    key.values(),
                    item.bidCloseAt,
                    item.openAt,
                    item.reason,
                    item.jointSupplyAgreementCloseAt,
                ),
            ),
            key,
            previousResultId,
            item.bidCloseAt,
            item.openAt,
            item.reason,
        )
    }

    private fun participant(
        source: BidNoticeResultSourcePayloadRecord,
        target: BidNoticeResultLockedTarget,
        parent: BidNoticeResultParentNotice,
        item: NaraBidResultParticipantItem,
    ) = BidNoticeResultParticipantStageCommand(
        target.id,
        source.id,
        source.sourceOperation,
        source.pageNo,
        item.itemIndex,
        item.sourceVersionAt,
        item.executionKey(parent.id),
        item.openingRank,
        item.businessNo,
        item.participantName,
        item.ceoName,
        item.bidAmount,
        item.bidRate,
        item.bidAt,
        item.remark,
        item.drawNumber1,
        item.drawNumber2,
        item.bidPriceEvaluationValue,
        item.technicalNatureEvaluationValue,
        item.technicalEvaluationValue,
        item.totalEvaluationAmountValue,
    )

    private fun reserve(
        source: BidNoticeResultSourcePayloadRecord,
        target: BidNoticeResultLockedTarget,
        parent: BidNoticeResultParentNotice,
        item: NaraBidResultReservePriceItem,
    ) = BidNoticeResultReserveStageCommand(
        target.id,
        source.id,
        source.sourceOperation,
        source.pageNo,
        item.itemIndex,
        item.sourceVersionAt,
        item.executionKey(parent.id),
        item.candidate?.sequenceNo,
        item.candidate?.price,
        item.selected,
        item.drawCount,
        item.writtenAt,
        item.plannedPrice,
        item.baseAmount,
        item.declaredReservePriceCount,
        item.winnerSelectionBasis,
        item.openedAt,
        item.baseAmountUpperCount,
        item.plannedPricePureConstructionCost,
    )

    private fun mapFailure(
        failure: kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemFailure,
        target: BidNoticeResultLockedTarget?,
    ) = BidNoticeResultFailureCommand(
        failure.itemIndex,
        target?.id,
        target?.bidNoticeId,
        target?.bidResultId,
        failure.errorCode.name,
        failure.errorField,
        failure.errorMessage,
        failure.rawItemJson,
    )

    private fun missingParentFailure(
        item: NaraBidResultNormalizedItem,
        target: BidNoticeResultLockedTarget?,
    ) = BidNoticeResultFailureCommand(
        item.itemIndex,
        target?.id,
        target?.bidNoticeId,
        target?.bidResultId,
        BID_NOTICE_NOT_FOUND,
        null,
        "BID_RESULT item의 부모 공고를 찾을 수 없습니다. " +
            "bidNtceNo=${item.key.bidNoticeNo}, bidNtceOrd=${item.key.bidNoticeOrder}",
        item.rawItemJson,
    )

    private fun businessTypeFailure(
        item: NaraBidResultNormalizedItem,
        target: BidNoticeResultLockedTarget?,
        parent: BidNoticeResultParentNotice,
    ) = BidNoticeResultFailureCommand(
        item.itemIndex,
        target?.id,
        parent.id,
        target?.bidResultId,
        BID_NOTICE_BUSINESS_TYPE_MISMATCH,
        null,
        "BID_RESULT source와 부모 공고의 업무 유형이 다릅니다.",
        item.rawItemJson,
    )

    private fun NaraBidResultNormalizedItem.noticeKey() = BidNoticeResultNoticeKey(key.bidNoticeNo, key.bidNoticeOrder)

    private fun NaraBidResultNormalizedItem.executionKey(bidNoticeId: Long) =
        BidNoticeResultExecutionKey(bidNoticeId, key.bidClassificationNo, key.rebidNo)

    private fun BidNoticeResultExecutionKey.values() = listOf(bidNoticeId, bidClassificationNo, rebidNo)

    private fun BidNoticeResultPreparedItems.values(): List<NaraBidResultNormalizedItem> =
        when (this) {
            is BidNoticeResultPreparedItems.OpeningSummaries -> values
            is BidNoticeResultPreparedItems.Participants -> values
            is BidNoticeResultPreparedItems.FinalAwards -> values
            is BidNoticeResultPreparedItems.Failures -> values
            is BidNoticeResultPreparedItems.Rebids -> values
            is BidNoticeResultPreparedItems.ReservePrices -> values
        }

    private companion object {
        const val BID_NOTICE_NOT_FOUND = "BID_NOTICE_NOT_FOUND"
        const val BID_NOTICE_BUSINESS_TYPE_MISMATCH = "BID_NOTICE_BUSINESS_TYPE_MISMATCH"
    }
}

data class BidNoticeResultResolvedPage(
    val evidence: BidNoticeResultPageEvidenceCommand,
    val scalarProjections: List<BidNoticeResultScalarProjectionCommand>,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
)
