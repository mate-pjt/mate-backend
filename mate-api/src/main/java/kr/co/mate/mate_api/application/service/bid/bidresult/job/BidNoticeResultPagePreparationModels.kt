package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultBatchFailure
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultFailingItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultFinalAwardItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemFailure
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningSummaryItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultParticipantItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultRebidItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultReservePriceItem
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

data class BidNoticeResultPagePreparationContext(
    val sourcePayloadId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
    val businessType: BidType,
    val requestScope: BidNoticeResultRequestScope,
    val requestedPageNo: Int,
    val requestedNumOfRows: Int,
    val fetchedAt: OffsetDateTime,
    val requestedBidNoticeNo: String? = null,
    val requestedBidNoticeOrder: String? = null,
    val requestedBidClassificationNo: String? = null,
    val requestedRebidNo: String? = null,
)

/** 단건 호출을 시작한 기존 target key이며 응답에서 발견한 새 result key와 구분한다. */
data class BidNoticeResultRequestedTargetKey(
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val bidClassificationNo: String?,
    val rebidNo: String?,
)

sealed interface BidNoticeResultPagePreparationResult {
    data class Page(
        val sourcePayloadId: Long,
        val sourceOperation: BidNoticeResultSourceOperation,
        val requestedTargetKey: BidNoticeResultRequestedTargetKey?,
        val observation: BidNoticeResultPreparedPageObservation,
        val items: BidNoticeResultPreparedItems,
        val itemFailures: List<NaraBidResultItemFailure>,
    ) : BidNoticeResultPagePreparationResult

    data class BatchFailure(
        val sourcePayloadId: Long,
        val sourceOperation: BidNoticeResultSourceOperation,
        val failure: NaraBidResultBatchFailure,
    ) : BidNoticeResultPagePreparationResult
}

data class BidNoticeResultPreparedPageObservation(
    val envelopeStatus: NaraBidResultEnvelopeStatus,
    val pageNo: Int,
    val numOfRows: Int,
    val totalCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
)

sealed interface BidNoticeResultPreparedItems {
    val size: Int

    data class OpeningSummaries(
        val values: List<NaraBidResultOpeningSummaryItem>,
    ) : BidNoticeResultPreparedItems {
        override val size: Int = values.size
    }

    data class Participants(
        val values: List<NaraBidResultParticipantItem>,
    ) : BidNoticeResultPreparedItems {
        override val size: Int = values.size
    }

    data class FinalAwards(
        val values: List<NaraBidResultFinalAwardItem>,
    ) : BidNoticeResultPreparedItems {
        override val size: Int = values.size
    }

    data class Failures(
        val values: List<NaraBidResultFailingItem>,
    ) : BidNoticeResultPreparedItems {
        override val size: Int = values.size
    }

    data class Rebids(
        val values: List<NaraBidResultRebidItem>,
    ) : BidNoticeResultPreparedItems {
        override val size: Int = values.size
    }

    data class ReservePrices(
        val values: List<NaraBidResultReservePriceItem>,
    ) : BidNoticeResultPreparedItems {
        override val size: Int = values.size
    }
}
