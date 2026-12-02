package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessClaim
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessPayload
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReviewPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentReprocessFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeAValueComponentDefinitionResult
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountPayloadParser
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 승인된 A 구성항목을 원문 저장 데이터에 cursor batch로 제한 재적용한다. */
@Service
class BidNoticeAValueComponentReprocessService(
    private val reviewPort: BidNoticeAValueComponentReviewPort,
    private val finalizer: BidNoticeAValueComponentReprocessFinalizer,
    private val parser: NaraBidNoticeBaseAmountPayloadParser,
    private val clock: Clock,
) : BidNoticeAValueComponentReprocessUseCase {
    override fun processNext(): Boolean {
        val claim = finalizer.claimNextBatch(OffsetDateTime.now(clock)) ?: return false
        try {
            val loaded = reviewPort.findPayloadBatch(claim, BATCH_SIZE + 1)
            val payloads = loaded.take(BATCH_SIZE)
            val items = payloads.flatMap { prepare(claim, it) }
            check(
                finalizer.finalizeBatch(
                    BidNoticeAValueComponentReprocessFinalizeCommand(
                        claim = claim,
                        payloads = payloads,
                        items = items,
                        hasMore = loaded.size > BATCH_SIZE,
                        finalizedAt = OffsetDateTime.now(clock),
                    ),
                ),
            ) {
                "A 구성항목 재처리 cursor가 변경되어 batch를 확정할 수 없습니다. requestId=${claim.requestId}"
            }
            return true
        } catch (exception: BidNoticeAValueComponentReprocessPermanentException) {
            finalizer.recordPermanentFailure(
                requestId = claim.requestId,
                failedAt = OffsetDateTime.now(clock),
                errorCode = exception.errorCode,
                errorMessage = exception.message ?: "A 구성항목 재처리 불변식 오류가 발생했습니다.",
            )
            return true
        } catch (exception: DataAccessException) {
            finalizer.recordTransientFailure(
                requestId = claim.requestId,
                previousFailureCount = claim.consecutiveFailureCount,
                failedAt = OffsetDateTime.now(clock),
                errorCode = "DATABASE_TEMPORARILY_UNAVAILABLE",
                errorMessage = "A 구성항목 재처리 저장소를 일시적으로 사용할 수 없습니다.",
            )
            return true
        } catch (exception: RuntimeException) {
            finalizer.recordPermanentFailure(
                requestId = claim.requestId,
                failedAt = OffsetDateTime.now(clock),
                errorCode = "REPROCESS_INVARIANT_VIOLATION",
                errorMessage = exception.message ?: "A 구성항목 재처리 중 시스템 불변식 오류가 발생했습니다.",
            )
            return true
        }
    }

    override fun retry(requestId: Long): BidNoticeAValueComponentReprocessResult = finalizer.retry(requestId, OffsetDateTime.now(clock))

    private fun prepare(
        claim: BidNoticeAValueComponentReprocessClaim,
        payload: BidNoticeAValueComponentReprocessPayload,
    ): List<BidNoticeAValueComponentReprocessItem> {
        val definition =
            BidNoticeAValueComponentDefinitionResult(
                id = claim.definitionId,
                sourceAmountField = claim.sourceAmountField,
                inclusionMode = claim.inclusionMode,
                sourceFlagField = claim.sourceFlagField,
                effectiveFrom = claim.effectiveFrom,
                effectiveTo = claim.effectiveTo,
            )
        val parsed =
            parser.parse(
                payloadJson = payload.payloadJson,
                sourceOperation = payload.sourceOperation,
                businessType = payload.businessType,
                requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
                requestedBidNtceNo = null,
                requestedBidNtceOrd = null,
                fetchedAt = payload.fetchedAt,
                definitions = listOf(definition),
            )
        parsed.batchFailure?.let {
            throw BidNoticeAValueComponentReprocessPermanentException(
                errorCode = "INVALID_STORED_PAYLOAD_ENVELOPE",
                message =
                    "저장된 원문 응답 envelope를 재처리할 수 없습니다. " +
                        "sourcePayloadId=${payload.sourcePayloadId}, code=${it.errorCode}",
            )
        }
        val successes =
            parsed.items.map { item ->
                val snapshot = item.aValueSnapshot
                val component = snapshot?.components?.firstOrNull { it.definitionId == claim.definitionId }
                BidNoticeAValueComponentReprocessItem(
                    sourcePayloadId = payload.sourcePayloadId,
                    sourceOperation = payload.sourceOperation,
                    sourceAt = snapshot?.sourceAt ?: item.baseAmountSnapshot?.sourceInputAt ?: payload.fetchedAt,
                    itemIndex = item.itemIndex,
                    bidNtceNo = item.bidNtceNo,
                    bidNtceOrd = item.bidNtceOrd,
                    amount = component?.amount,
                    included = component?.included,
                    sourceFlagValue = component?.sourceFlagValue,
                    errorCode = null,
                    errorField = null,
                    errorMessage = null,
                )
            }
        val failures =
            parsed.failures.map {
                BidNoticeAValueComponentReprocessItem(
                    sourcePayloadId = payload.sourcePayloadId,
                    sourceOperation = payload.sourceOperation,
                    sourceAt = payload.fetchedAt,
                    itemIndex = it.itemIndex,
                    bidNtceNo = it.bidNtceNo,
                    bidNtceOrd = it.bidNtceOrd,
                    amount = null,
                    included = null,
                    sourceFlagValue = null,
                    errorCode = it.errorCode,
                    errorField = it.errorField,
                    errorMessage = it.errorMessage,
                )
            }
        return successes + failures
    }

    private companion object {
        private const val BATCH_SIZE = 100
    }
}

private class BidNoticeAValueComponentReprocessPermanentException(
    val errorCode: String,
    message: String,
) : RuntimeException(message)
