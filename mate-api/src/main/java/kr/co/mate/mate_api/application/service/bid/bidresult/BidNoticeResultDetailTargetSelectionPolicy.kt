package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailCandidate
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailTargetInsertItem
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 이번 Run의 정상 summary discovery를 source별 direct target snapshot으로 결정한다. */
@Component
class BidNoticeResultDetailTargetSelectionPolicy {
    fun select(
        collectionRunId: Long,
        candidates: List<BidNoticeResultDetailCandidate>,
    ): List<BidNoticeResultDetailTargetInsertItem> {
        val unique = candidates.distinctBy(BidNoticeResultDetailCandidate::bidResultId)
        val resultTargets = unique.flatMap { candidate -> resultTargets(collectionRunId, candidate) }
        val noticeTargets =
            unique
                .groupBy(BidNoticeResultDetailCandidate::bidNoticeId)
                .values
                .flatMap { noticeCandidates -> noticeTargets(collectionRunId, noticeCandidates) }
        return (resultTargets + noticeTargets).sortedWith(
            compareBy(
                BidNoticeResultDetailTargetInsertItem::bidNoticeId,
                { it.sourceOperation.name },
                { it.bidResultId ?: 0L },
            ),
        )
    }

    private fun resultTargets(
        runId: Long,
        candidate: BidNoticeResultDetailCandidate,
    ): List<BidNoticeResultDetailTargetInsertItem> =
        buildList {
            addIfNeeded(runId, candidate, BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT) {
                it !in NORMAL_OBSERVATIONS
            }
            if (candidate.resultStatus == RESULT_UNSUCCESSFUL) {
                addIfNeeded(runId, candidate, BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_FAILING) {
                    it !in NORMAL_OBSERVATIONS
                }
            }
            if (candidate.resultStatus in setOf(RESULT_UNSUCCESSFUL, RESULT_REBID)) {
                addIfNeeded(runId, candidate, BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_REBID) {
                    it != HAS_ROWS
                }
            }
        }

    private fun MutableList<BidNoticeResultDetailTargetInsertItem>.addIfNeeded(
        runId: Long,
        candidate: BidNoticeResultDetailCandidate,
        operation: BidNoticeResultSourceOperation,
        needed: (String?) -> Boolean,
    ) {
        if (!needed(candidate.sourceStates[operation])) return
        add(target(runId, operation, candidate, candidate.bidResultId, emptyList()))
    }

    private fun noticeTargets(
        runId: Long,
        candidates: List<BidNoticeResultDetailCandidate>,
    ): List<BidNoticeResultDetailTargetInsertItem> {
        val first = candidates.first()
        if (candidates.any { it.businessType != first.businessType }) {
            throw MateException(
                GlobalErrorCode.INTERNAL_SERVER_ERROR,
                "같은 공고의 BID_RESULT discovery businessType이 서로 다릅니다. bidNoticeId=${first.bidNoticeId}",
            )
        }
        val resultIds = candidates.map(BidNoticeResultDetailCandidate::bidResultId).distinct().sorted()
        val targets = mutableListOf<BidNoticeResultDetailTargetInsertItem>()
        val finalAwardOperation = finalAwardOperation(first.businessType)
        if (candidates.any { it.resultStatus !in TERMINAL_RESULTS && it.sourceStates[finalAwardOperation] != HAS_ROWS }) {
            targets += target(runId, finalAwardOperation, first, null, resultIds)
        }
        val reserveOperation = reserveOperation(first.businessType)
        if (candidates.any { it.sourceStates[reserveOperation] != HAS_ROWS }) {
            targets += target(runId, reserveOperation, first, null, resultIds)
        }
        return targets
    }

    private fun target(
        runId: Long,
        operation: BidNoticeResultSourceOperation,
        candidate: BidNoticeResultDetailCandidate,
        bidResultId: Long?,
        targetResultIds: List<Long>,
    ) = BidNoticeResultDetailTargetInsertItem(
        sourceOperation = operation,
        businessType = candidate.businessType,
        bidNoticeId = candidate.bidNoticeId,
        bidResultId = bidResultId,
        targetResultIds = targetResultIds,
        directRequestKey = BidNoticeResultDetailRequestKey.create(runId, operation, candidate.bidNoticeId, bidResultId),
    )

    private fun finalAwardOperation(type: BidType) =
        when (type) {
            BidType.GOODS -> BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_THNG
            BidType.CONSTRUCTION -> BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK
            BidType.SERVICE -> BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_SERVC
        }

    private fun reserveOperation(type: BidType) =
        when (type) {
            BidType.GOODS -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_THNG_PREPAR_PC_DETAIL
            BidType.CONSTRUCTION -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL
            BidType.SERVICE -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL
        }

    private companion object {
        const val HAS_ROWS = "HAS_ROWS"
        const val NO_ROWS = "NO_ROWS"
        const val RESULT_UNSUCCESSFUL = "UNSUCCESSFUL"
        const val RESULT_REBID = "REBID"
        val NORMAL_OBSERVATIONS = setOf(HAS_ROWS, NO_ROWS)
        val TERMINAL_RESULTS = setOf("AWARDED", RESULT_UNSUCCESSFUL, RESULT_REBID)
    }
}
