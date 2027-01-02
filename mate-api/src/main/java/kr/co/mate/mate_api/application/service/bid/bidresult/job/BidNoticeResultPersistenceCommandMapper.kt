package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultObservationCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultOtherWinner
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
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemFailure
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultNormalizedItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningSummaryItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultParticipantItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultRebidItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultReservePriceItem
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.OffsetDateTime

/** prepared item에 부모 ID를 결합하고 persistence 전용 command로 변환한다. */
@Component
class BidNoticeResultPersistenceCommandMapper(
    private val fingerprint: BidNoticeResultContentFingerprint,
) {
    /** 성공 item과 exact 공고 key가 남은 실패 item을 함께 모아 parent 공고를 한 번에 조회하게 한다. */
    fun noticeKeys(prepared: BidNoticeResultPagePreparationResult.Page): Set<BidNoticeResultNoticeKey> =
        prepared.items.values().mapTo(linkedSetOf()) { item -> item.noticeKey() }.also { keys ->
            prepared.itemFailures.mapNotNullTo(keys) { it.noticeKeyOrNull() }
        }

    /** source·target·parent 소유권을 검증해 성공 projection과 안전하게 귀속된 실패 evidence를 조립한다. */
    fun map(
        source: BidNoticeResultSourcePayloadRecord,
        prepared: BidNoticeResultPagePreparationResult.Page,
        target: BidNoticeResultLockedTarget?,
        parents: Map<BidNoticeResultNoticeKey, BidNoticeResultParentNotice>,
        processedAt: OffsetDateTime,
    ): BidNoticeResultResolvedPage {
        val scalar = mutableListOf<BidNoticeResultScalarProjectionCommand>()
        val finalAwards = mutableListOf<Pair<BidNoticeResultParentNotice, NaraBidResultFinalAwardItem>>()
        val participants = mutableListOf<BidNoticeResultParticipantStageCommand>()
        val reserves = mutableListOf<BidNoticeResultReserveStageCommand>()
        val failures = prepared.itemFailures.map { failure -> mapFailure(failure, source, target, parents) }.toMutableList()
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
                is NaraBidResultFinalAwardItem -> finalAwards += parent to item
                is NaraBidResultFailingItem -> scalar += failing(source, target, parent, item, processedAt)
                is NaraBidResultRebidItem -> scalar += rebid(source, requireNotNull(target), parent, item, processedAt)
                is NaraBidResultParticipantItem -> participants += participant(source, requireNotNull(target), parent, item)
                is NaraBidResultReservePriceItem -> reserves += reserve(source, requireNotNull(target), parent, item)
            }
        }
        val succeeded = scalar.size + finalAwards.size + participants.size + reserves.size
        val otherWinners = finalAwards(source, target, finalAwards, processedAt)
        scalar += otherWinners.keys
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
            otherWinners = otherWinners,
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

    /**
     * 물품 공고는 한 분류에 낙찰자가 여러 곳일 수 있어, 같은 결과를 같은 시각에 등록한 item을 한 command로 묶는다.
     * 응답 순서가 바뀌어도 대표가 같도록 낙찰금액이 가장 낮은 업체를 대표로 둔다.
     */
    private fun finalAwards(
        source: BidNoticeResultSourcePayloadRecord,
        target: BidNoticeResultLockedTarget?,
        awards: List<Pair<BidNoticeResultParentNotice, NaraBidResultFinalAwardItem>>,
        observedAt: OffsetDateTime,
    ): Map<BidNoticeResultScalarProjectionCommand.FinalAward, List<BidNoticeResultOtherWinner>> =
        awards
            .groupBy { (parent, item) -> item.executionKey(parent.id) to item.sourceVersionAt.toInstant() }
            .entries
            .associate { (identity, sameResult) ->
                val winners =
                    sameResult
                        .map { it.second }
                        .distinctBy { it.winnerValues() }
                        .sortedWith(
                            compareBy<NaraBidResultFinalAwardItem, BigDecimal?>(nullsLast()) { it.successfulBidAmount }
                                .thenBy { it.winnerBusinessNo },
                        )
                finalAward(source, target, identity.first, winners.first(), winners.drop(1), observedAt) to
                    winners.drop(1).map { it.toOtherWinner() }
            }

    private fun finalAward(
        source: BidNoticeResultSourcePayloadRecord,
        target: BidNoticeResultLockedTarget?,
        key: BidNoticeResultExecutionKey,
        item: NaraBidResultFinalAwardItem,
        others: List<NaraBidResultFinalAwardItem>,
        observedAt: OffsetDateTime,
    ): BidNoticeResultScalarProjectionCommand.FinalAward {
        val values =
            listOf(
                "FINAL_AWARD",
                key.values(),
            ) + item.winnerValues() + others.map { it.winnerValues() }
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

    private fun NaraBidResultFinalAwardItem.toOtherWinner() =
        BidNoticeResultOtherWinner(
            winnerName,
            winnerBusinessNo,
            winnerCeoName,
            winnerAddress,
            winnerPhone,
            successfulBidAmount,
            successfulBidRate,
            successfulBidDate,
        )

    /** 낙찰자가 한 곳일 때의 fingerprint가 이미 저장된 값과 같아야 하므로 순서와 항목을 바꾸지 않는다. */
    private fun NaraBidResultFinalAwardItem.winnerValues(): List<Any?> =
        listOf(
            participantCount,
            winnerName,
            winnerBusinessNo,
            winnerCeoName,
            winnerAddress,
            winnerPhone,
            successfulBidAmount,
            successfulBidRate,
            openedAt,
            successfulBidDate,
            successfulBidOfficer,
        )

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

    /** target 또는 parent가 증명한 공고 소유권 안에서만 parser 실패의 nullable exact identity를 귀속한다. */
    private fun mapFailure(
        failure: NaraBidResultItemFailure,
        source: BidNoticeResultSourcePayloadRecord,
        target: BidNoticeResultLockedTarget?,
        parents: Map<BidNoticeResultNoticeKey, BidNoticeResultParentNotice>,
    ): BidNoticeResultFailureCommand {
        val failureNoticeKey = failure.noticeKeyOrNull()
        val targetOwnsFailure =
            target != null &&
                (
                    failureNoticeKey == null ||
                        (target.bidNoticeNo == failureNoticeKey.bidNoticeNo && target.bidNoticeOrder == failureNoticeKey.bidNoticeOrder)
                )
        val parent = failureNoticeKey?.let(parents::get)
        val parentOwnsFailure = target == null && parent != null && parent.businessType == source.businessType
        val ownerNoticeId =
            when {
                targetOwnsFailure -> requireNotNull(target).bidNoticeId
                parentOwnsFailure -> requireNotNull(parent).id
                else -> null
            }
        val ownerResultId = target?.bidResultId.takeIf { targetOwnsFailure }
        val identity =
            if (ownerNoticeId == null) {
                null
            } else {
                failureIdentity(failure.bidClassificationNo, failure.rebidNo, target.takeIf { targetOwnsFailure })
            }
        return BidNoticeResultFailureCommand(
            failure.itemIndex,
            target?.id.takeIf { targetOwnsFailure },
            ownerNoticeId,
            ownerResultId,
            identity?.first,
            identity?.second,
            failure.errorCode.name,
            failure.errorField,
            failure.errorMessage,
            failure.rawItemJson,
        )
    }

    /** 부모 공고가 없어도 원천 exact key와 target이 모순되지 않으면 향후 attribution 근거로 보존한다. */
    private fun missingParentFailure(
        item: NaraBidResultNormalizedItem,
        target: BidNoticeResultLockedTarget?,
    ): BidNoticeResultFailureCommand {
        val identity = failureIdentity(item.key.bidClassificationNo, item.key.rebidNo, target)
        return BidNoticeResultFailureCommand(
            item.itemIndex,
            target?.id,
            target?.bidNoticeId,
            target?.bidResultId,
            identity?.first,
            identity?.second,
            BID_NOTICE_NOT_FOUND,
            null,
            "BID_RESULT item의 부모 공고를 찾을 수 없습니다. " +
                "bidNtceNo=${item.key.bidNoticeNo}, bidNtceOrd=${item.key.bidNoticeOrder}",
            item.rawItemJson,
        )
    }

    /** 업무유형 불일치 실패를 부모 공고에 귀속하되 target과 일치하는 exact key만 보존한다. */
    private fun businessTypeFailure(
        item: NaraBidResultNormalizedItem,
        target: BidNoticeResultLockedTarget?,
        parent: BidNoticeResultParentNotice,
    ): BidNoticeResultFailureCommand {
        val identity = failureIdentity(item.key.bidClassificationNo, item.key.rebidNo, target)
        return BidNoticeResultFailureCommand(
            item.itemIndex,
            target?.id,
            parent.id,
            target?.bidResultId,
            identity?.first,
            identity?.second,
            BID_NOTICE_BUSINESS_TYPE_MISMATCH,
            null,
            "BID_RESULT source와 부모 공고의 업무 유형이 다릅니다.",
            item.rawItemJson,
        )
    }

    /** result target과 모순되지 않는 안전한 failure identity 후보만 persistence에 전달한다. */
    private fun failureIdentity(
        bidClassificationNo: String?,
        rebidNo: String?,
        target: BidNoticeResultLockedTarget?,
    ): Pair<String, String?>? {
        if (bidClassificationNo == null) return null
        if (
            target?.bidResultId != null &&
            (target.bidClassificationNo != bidClassificationNo || (rebidNo != null && target.rebidNo != rebidNo))
        ) {
            return null
        }
        return bidClassificationNo to rebidNo
    }

    /** 공고번호와 차수가 모두 남은 실패만 parent lookup에 사용할 exact 공고 key로 만든다. */
    private fun NaraBidResultItemFailure.noticeKeyOrNull(): BidNoticeResultNoticeKey? {
        val bidNoticeNo = bidNoticeNo ?: return null
        val bidNoticeOrder = bidNoticeOrder ?: return null
        return BidNoticeResultNoticeKey(bidNoticeNo, bidNoticeOrder)
    }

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
    /** 낙찰 command마다 대표와 함께 낙찰된 나머지 업체다. 한 곳뿐이면 빈 목록이다. */
    val otherWinners: Map<BidNoticeResultScalarProjectionCommand.FinalAward, List<BidNoticeResultOtherWinner>> = emptyMap(),
)
