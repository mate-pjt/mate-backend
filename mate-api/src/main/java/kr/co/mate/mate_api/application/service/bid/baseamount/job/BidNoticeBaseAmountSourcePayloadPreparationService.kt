package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountBusinessTypePolicy
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountPayloadParser
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.springframework.stereotype.Service
import java.time.OffsetDateTime

/** 원문을 파싱하고 finalizer가 저장할 기초금액/A 결과를 준비한다. */
@Service
class BidNoticeBaseAmountSourcePayloadPreparationService(
    private val sourcePayloadPort: BidNoticeBaseAmountSourcePayloadPort,
    private val parser: NaraBidNoticeBaseAmountPayloadParser,
    private val businessTypePolicy: BidNoticeBaseAmountBusinessTypePolicy,
    private val preparationPolicy: BidNoticeBaseAmountPreparationPolicy,
) {
    /** DB transaction 밖에서 파싱한 결과에 저장 원문의 업무 유형을 함께 보존한다. */
    fun prepare(
        saved: BidNoticeBaseAmountSourcePayloadResult,
        preparedAt: OffsetDateTime,
    ): BidNoticeBaseAmountSourcePayloadPreparedResult {
        if (
            saved.sourceOperation == BidNoticeBaseAmountSourceOperation.A_VALUE &&
            saved.businessType != BidType.CONSTRUCTION
        ) {
            throw NaraSourcePayloadJobPermanentException("A_VALUE 원문은 공사 업무 유형에서만 처리할 수 있습니다.")
        }
        businessTypePolicy.validateAllowed(saved.sourceOperation.toTargetType(), saved.businessType)
        val definitions = sourcePayloadPort.findComponentDefinitions()
        val parsed =
            parser.parse(
                payloadJson = saved.payloadJson,
                sourceOperation = saved.sourceOperation,
                businessType = saved.businessType,
                requestScope = saved.requestScope,
                requestedBidNtceNo = saved.requestedBidNtceNo,
                requestedBidNtceOrd = saved.requestedBidNtceOrd,
                fetchedAt = saved.fetchedAt,
                definitions = definitions,
            )
        parsed.batchFailure?.let { failure ->
            return BidNoticeBaseAmountSourcePayloadPreparedResult.BatchFailure(
                businessType = saved.businessType,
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
        val valueCandidates = preparationPolicy.selectValueCandidates(parsed.items)
        if (valueCandidates.size > parsed.items.size) {
            throw NaraSourcePayloadJobPermanentException(
                "기초금액 DB 적용 candidate 수가 원문 성공 item 수를 초과합니다. " +
                    "sourcePayloadId=${saved.id}, succeededItemCount=${parsed.items.size}, candidateCount=${valueCandidates.size}",
            )
        }
        return BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize(
            businessType = saved.businessType,
            command =
                BidNoticeBaseAmountNormalizeCommand(
                    sourcePayloadId = saved.id,
                    sourceOperation = saved.sourceOperation,
                    businessType = saved.businessType,
                    requestScope = saved.requestScope,
                    targetBidNoticeId = saved.targetBidNoticeId,
                    requestedBidNtceNo = saved.requestedBidNtceNo,
                    requestedBidNtceOrd = saved.requestedBidNtceOrd,
                    itemCount = saved.itemCount,
                    excludedItemCount = parsed.excludedItemCount,
                    items = parsed.items,
                    valueCandidates = valueCandidates,
                    completeSnapshot = preparationPolicy.completeSnapshot(saved, parsed),
                    failures = parsed.failures,
                    candidates = parsed.candidates,
                    sourcePayloadFetchedAt = saved.fetchedAt,
                    checkedAt = saved.fetchedAt,
                    normalizedAt = preparedAt,
                    wholeFirstPage = preparationPolicy.isWholeFirstPage(saved, parsed),
                ),
        )
    }

    private fun BidNoticeBaseAmountSourceOperation.toTargetType() =
        when (this) {
            BidNoticeBaseAmountSourceOperation.BASE_AMOUNT ->
                BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT

            BidNoticeBaseAmountSourceOperation.A_VALUE ->
                BidNoticeBaseAmountCollectionTargetType.A_VALUE
        }

    private companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
