package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountPayloadParser
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import org.springframework.stereotype.Service
import java.time.OffsetDateTime

/** 원문을 파싱하고 finalizer가 저장할 기초금액/A 결과를 준비한다. */
@Service
class BidNoticeBaseAmountSourcePayloadPreparationService(
    private val sourcePayloadPort: BidNoticeBaseAmountSourcePayloadPort,
    private val parser: NaraBidNoticeBaseAmountPayloadParser,
) {
    fun prepare(
        saved: BidNoticeBaseAmountSourcePayloadResult,
        preparedAt: OffsetDateTime,
    ): BidNoticeBaseAmountSourcePayloadPreparedResult {
        val definitions = sourcePayloadPort.findComponentDefinitions()
        val parsed =
            parser.parse(
                payloadJson = saved.payloadJson,
                sourceOperation = saved.sourceOperation,
                requestScope = saved.requestScope,
                requestedBidNtceNo = saved.requestedBidNtceNo,
                requestedBidNtceOrd = saved.requestedBidNtceOrd,
                fetchedAt = saved.fetchedAt,
                definitions = definitions,
            )
        parsed.batchFailure?.let { failure ->
            return BidNoticeBaseAmountSourcePayloadPreparedResult.BatchFailure(
                itemCount = saved.itemCount,
                errorMessage =
                    (
                        "batchFailure code=${failure.errorCode}, " +
                            "field=${failure.errorField ?: ""}, message=${failure.errorMessage}"
                    ).take(MAX_ERROR_MESSAGE_LENGTH),
                processedAt = preparedAt,
            )
        }
        if (parsed.itemCount != saved.itemCount) {
            throw NaraSourcePayloadJobPermanentException(
                "기초금액 원문 item 수와 파싱 결과 건수가 일치하지 않습니다. " +
                    "sourcePayloadId=${saved.id}, itemCount=${saved.itemCount}, parsedItemCount=${parsed.itemCount}",
            )
        }
        return BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize(
            BidNoticeBaseAmountNormalizeCommand(
                sourcePayloadId = saved.id,
                sourceOperation = saved.sourceOperation,
                requestScope = saved.requestScope,
                targetBidNoticeId = saved.targetBidNoticeId,
                requestedBidNtceNo = saved.requestedBidNtceNo,
                requestedBidNtceOrd = saved.requestedBidNtceOrd,
                itemCount = saved.itemCount,
                excludedItemCount = parsed.excludedItemCount,
                items = parsed.items,
                failures = parsed.failures,
                candidates = parsed.candidates,
                sourcePayloadFetchedAt = saved.fetchedAt,
                checkedAt = saved.fetchedAt,
                normalizedAt = preparedAt,
            ),
        )
    }

    private companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
