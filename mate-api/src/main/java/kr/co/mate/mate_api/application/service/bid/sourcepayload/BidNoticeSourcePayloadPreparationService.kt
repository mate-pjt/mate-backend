package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result.SourcePayloadInsertResult
import kr.co.mate.mate_api.application.service.bid.sourcepayload.parser.NaraBidNoticePayloadParser
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 공고 목록 원문을 파싱하고 DB 쓰기 전 준비 결과로 변환한다. */
@Service
class BidNoticeSourcePayloadPreparationService(
    private val parser: NaraBidNoticePayloadParser,
    private val clock: Clock,
) {
    fun prepare(sourcePayload: SourcePayloadInsertResult): BidNoticeSourcePayloadPreparedResult {
        val parseResult = parser.parse(sourcePayload.payloadJson)
        val processedAt = OffsetDateTime.now(clock)
        val batchFailure = parseResult.batchFailure
        if (batchFailure != null) {
            return BidNoticeSourcePayloadPreparedResult.BatchFailure(
                sourcePayloadId = sourcePayload.id,
                itemCount = sourcePayload.itemCount,
                processedAt = processedAt,
                errorMessage =
                    (
                        "batchFailure code=${batchFailure.errorCode.name}, " +
                            "field=${batchFailure.errorField ?: ""}, message=${batchFailure.errorMessage}"
                    ).take(MAX_ERROR_MESSAGE_LENGTH),
            )
        }

        val preparedItemCount = parseResult.parsedItems.size + parseResult.itemFailures.size
        if (preparedItemCount != sourcePayload.itemCount) {
            throw NaraSourcePayloadJobPermanentException(
                "공고 목록 원문 item 수와 파싱 결과 건수가 일치하지 않습니다. " +
                    "sourcePayloadId=${sourcePayload.id}, itemCount=${sourcePayload.itemCount}, preparedItemCount=$preparedItemCount",
            )
        }

        return BidNoticeSourcePayloadPreparedResult.Page(
            sourcePayloadId = sourcePayload.id,
            itemCount = sourcePayload.itemCount,
            processedAt = processedAt,
            collectionRunId = sourcePayload.collectionRunId,
            collectionOperation = sourcePayload.collectionOperation,
            parseResult = parseResult,
        )
    }

    private companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
