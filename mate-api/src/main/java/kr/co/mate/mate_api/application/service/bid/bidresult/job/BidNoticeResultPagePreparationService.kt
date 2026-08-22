package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetBinding
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultBatchFailure
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeParseResult
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeParser
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemFailure
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemNormalizationContext
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemNormalizer
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemParseException
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultNormalizedItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultParseErrorCode
import kr.co.mate.mate_api.domain.bid.service.BidNoticeResultClassificationIdentityPolicy
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode

/** source payload 한 page만 정규화하며 DB나 Job 상태를 변경하지 않는다. */
@Service
class BidNoticeResultPagePreparationService(
    private val envelopeParser: NaraBidResultEnvelopeParser,
    normalizers: List<NaraBidResultItemNormalizer>,
) {
    private val normalizersByGroup = normalizers.associateBy(NaraBidResultItemNormalizer::semanticGroup)

    init {
        require(normalizersByGroup.size == normalizers.size) { "BID_RESULT 의미 그룹 normalizer가 중복 등록됐습니다." }
        require(normalizersByGroup.keys == BidNoticeResultSemanticGroup.entries.toSet()) {
            "BID_RESULT 의미 그룹 normalizer가 모두 등록되지 않았습니다. groups=${normalizersByGroup.keys}"
        }
    }

    fun prepare(
        context: BidNoticeResultPagePreparationContext,
        payloadJson: JsonNode,
    ): BidNoticeResultPagePreparationResult {
        validateContext(context)?.let { return batchFailure(context, it) }
        val envelope =
            when (
                val parsed =
                    envelopeParser.parse(
                        payloadJson = payloadJson,
                        requestedPageNo = context.requestedPageNo,
                        requestedNumOfRows = context.requestedNumOfRows,
                    )
            ) {
                is NaraBidResultEnvelopeParseResult.Failure -> return batchFailure(context, parsed.failure)
                is NaraBidResultEnvelopeParseResult.Success -> parsed.envelope
            }

        val normalizer =
            requireNotNull(normalizersByGroup[context.sourceOperation.semanticGroup]) {
                "BID_RESULT normalizer가 없습니다. group=${context.sourceOperation.semanticGroup}"
            }
        val normalized = mutableListOf<NaraBidResultNormalizedItem>()
        val failures = mutableListOf<NaraBidResultItemFailure>()
        val normalizationContext =
            NaraBidResultItemNormalizationContext(
                sourceOperation = context.sourceOperation,
                businessType = context.businessType,
                requestScope = context.requestScope,
                fetchedAt = context.fetchedAt,
            )
        envelope.items.forEachIndexed { index, item ->
            if (!item.isObject) {
                failures += itemFailure(context, index, item, NaraBidResultParseErrorCode.ITEM_NOT_OBJECT, null, "나라장터 item이 객체가 아닙니다.")
                return@forEachIndexed
            }
            try {
                val normalizedItem = normalizer.normalize(normalizationContext, index, item)
                targetMismatch(context, normalizedItem)?.let { failure -> failures += failure } ?: run { normalized += normalizedItem }
            } catch (exception: NaraBidResultItemParseException) {
                failures +=
                    itemFailure(
                        context = context,
                        index = index,
                        item = item,
                        errorCode = exception.errorCode,
                        errorField = exception.errorField,
                        errorMessage = exception.message ?: "나라장터 item을 정규화할 수 없습니다.",
                    )
            }
        }

        val items = BidNoticeResultPreparedItemsFactory.create(context.sourceOperation.semanticGroup, normalized)
        return BidNoticeResultPagePreparationResult.Page(
            sourcePayloadId = context.sourcePayloadId,
            sourceOperation = context.sourceOperation,
            requestedTargetKey = context.requestedTargetKey(),
            observation =
                BidNoticeResultPreparedPageObservation(
                    envelopeStatus = envelope.status,
                    pageNo = envelope.pageNo,
                    numOfRows = envelope.numOfRows,
                    totalCount = envelope.totalCount,
                    succeededItemCount = items.size,
                    failedItemCount = failures.size,
                    excludedItemCount = 0,
                ),
            items = items,
            itemFailures = failures,
        )
    }

    private fun validateContext(context: BidNoticeResultPagePreparationContext): NaraBidResultBatchFailure? {
        if (!context.sourceOperation.supports(context.businessType, context.requestScope)) {
            return NaraBidResultBatchFailure(
                NaraBidResultParseErrorCode.UNEXPECTED_OPERATION_VALUE,
                null,
                "sourceOperation, businessType, requestScope 조합이 지원되지 않습니다.",
            )
        }
        if (context.requestScope == BidNoticeResultRequestScope.BID_NOTICE) {
            if (context.requestedBidNoticeNo.isNullOrBlank() || context.requestedBidNoticeOrder.isNullOrBlank()) {
                return NaraBidResultBatchFailure(
                    NaraBidResultParseErrorCode.MISSING_FIELD,
                    null,
                    "BID_NOTICE 요청에는 대상 공고번호와 차수가 필요합니다.",
                )
            }
            if (
                context.sourceOperation.targetBinding == BidNoticeResultTargetBinding.RESULT &&
                (context.requestedBidClassificationNo.isNullOrBlank() || context.requestedRebidNo.isNullOrBlank())
            ) {
                return NaraBidResultBatchFailure(
                    NaraBidResultParseErrorCode.MISSING_FIELD,
                    null,
                    "result-level 요청에는 입찰분류번호와 재입찰번호가 필요합니다.",
                )
            }
            if (
                context.sourceOperation.semanticGroup == BidNoticeResultSemanticGroup.REBID &&
                !context.requestedRebidNo.orEmpty().matches(REBID_NO_PATTERN)
            ) {
                return NaraBidResultBatchFailure(
                    NaraBidResultParseErrorCode.INVALID_REBID_SEQUENCE,
                    REBID_NO,
                    "재입찰 요청 rbidNo는 3자리 숫자여야 합니다.",
                )
            }
        }
        return null
    }

    private fun targetMismatch(
        context: BidNoticeResultPagePreparationContext,
        item: NaraBidResultNormalizedItem,
    ): NaraBidResultItemFailure? {
        if (context.requestScope != BidNoticeResultRequestScope.BID_NOTICE) return null
        val noticeMismatch =
            item.key.bidNoticeNo != context.requestedBidNoticeNo ||
                item.key.bidNoticeOrder != context.requestedBidNoticeOrder
        val classificationMismatch =
            context.sourceOperation.targetBinding == BidNoticeResultTargetBinding.RESULT &&
                item.key.bidClassificationNo != context.requestedBidClassificationNo
        val rebidMismatch =
            when (context.sourceOperation.semanticGroup) {
                BidNoticeResultSemanticGroup.REBID -> invalidRebidSequence(context.requestedRebidNo.orEmpty(), item.key.rebidNo)
                else ->
                    context.sourceOperation.targetBinding == BidNoticeResultTargetBinding.RESULT &&
                        item.key.rebidNo != context.requestedRebidNo
            }
        if (!noticeMismatch && !classificationMismatch && !rebidMismatch) return null
        val rebidSequenceFailure =
            context.sourceOperation.semanticGroup == BidNoticeResultSemanticGroup.REBID &&
                !noticeMismatch &&
                !classificationMismatch &&
                rebidMismatch
        return NaraBidResultItemFailure(
            itemIndex = item.itemIndex,
            bidNoticeNo = item.key.bidNoticeNo,
            bidNoticeOrder = item.key.bidNoticeOrder,
            sourceItemKey = item.key.sourceItemKey,
            bidClassificationNo = null,
            rebidNo = null,
            errorCode =
                if (rebidSequenceFailure) {
                    NaraBidResultParseErrorCode.INVALID_REBID_SEQUENCE
                } else {
                    NaraBidResultParseErrorCode.UNEXPECTED_TARGET_KEY
                },
            errorField = if (rebidSequenceFailure) REBID_NO else null,
            errorMessage =
                if (rebidSequenceFailure) {
                    "재입찰 응답 rbidNo는 요청보다 큰 3자리 후속 회차여야 합니다."
                } else {
                    "단건 응답 item의 결과 key가 요청 target과 다릅니다."
                },
            rawItemJson = item.rawItemJson,
        )
    }

    private fun invalidRebidSequence(
        requestedRebidNo: String,
        responseRebidNo: String,
    ): Boolean {
        if (!requestedRebidNo.matches(REBID_NO_PATTERN) || !responseRebidNo.matches(REBID_NO_PATTERN)) return true
        return responseRebidNo.toInt() <= requestedRebidNo.toInt()
    }

    private fun BidNoticeResultPagePreparationContext.requestedTargetKey(): BidNoticeResultRequestedTargetKey? =
        if (requestScope == BidNoticeResultRequestScope.BID_NOTICE) {
            BidNoticeResultRequestedTargetKey(
                bidNoticeNo = requireNotNull(requestedBidNoticeNo),
                bidNoticeOrder = requireNotNull(requestedBidNoticeOrder),
                bidClassificationNo = requestedBidClassificationNo,
                rebidNo = requestedRebidNo,
            )
        } else {
            null
        }

    /** 실패 item의 원문 exact key가 유효할 때만 분류·회차 후보를 보존하고 alias나 기본값은 만들지 않는다. */
    private fun itemFailure(
        context: BidNoticeResultPagePreparationContext,
        index: Int,
        item: JsonNode,
        errorCode: NaraBidResultParseErrorCode,
        errorField: String?,
        errorMessage: String,
    ): NaraBidResultItemFailure {
        val bidNoticeNo = item.path(BID_NOTICE_NO).evidenceText()
        val bidNoticeOrder = item.path(BID_NOTICE_ORDER).evidenceText()
        val classificationNo = item.path(BID_CLASSIFICATION_NO).evidenceText()
        val rebidNo = item.path(REBID_NO).evidenceText()
        val validClassificationNo =
            classificationNo?.takeIf {
                BidNoticeResultClassificationIdentityPolicy.isValid(context.businessType, it)
            }
        val validRebidNo = rebidNo?.takeIf { validClassificationNo != null && it.matches(REBID_NO_PATTERN) }
        return NaraBidResultItemFailure(
            itemIndex = index,
            bidNoticeNo = bidNoticeNo,
            bidNoticeOrder = bidNoticeOrder,
            sourceItemKey = listOf(bidNoticeNo, bidNoticeOrder, classificationNo, rebidNo).takeIf { null !in it }?.joinToString(":"),
            bidClassificationNo = validClassificationNo,
            rebidNo = validRebidNo,
            errorCode = errorCode,
            errorField = errorField,
            errorMessage = errorMessage,
            rawItemJson = item,
        )
    }

    private fun JsonNode.evidenceText(): String? =
        when {
            isString -> stringValue().trim().takeIf(String::isNotEmpty)
            isNumber -> numberValue().toString()
            else -> null
        }

    private fun batchFailure(
        context: BidNoticeResultPagePreparationContext,
        failure: NaraBidResultBatchFailure,
    ) = BidNoticeResultPagePreparationResult.BatchFailure(context.sourcePayloadId, context.sourceOperation, failure)

    private companion object {
        const val BID_NOTICE_NO = "bidNtceNo"
        const val BID_NOTICE_ORDER = "bidNtceOrd"
        const val BID_CLASSIFICATION_NO = "bidClsfcNo"
        const val REBID_NO = "rbidNo"
        val REBID_NO_PATTERN = Regex("\\d{3}")
    }
}
