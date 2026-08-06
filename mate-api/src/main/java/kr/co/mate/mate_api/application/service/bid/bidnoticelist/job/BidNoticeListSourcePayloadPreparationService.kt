package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.BidNoticeSourceVersionConflictException
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListPayloadParser
import kr.co.mate.mate_api.application.service.bid.consolidateBySourceVersion
import kr.co.mate.mate_api.application.service.bid.toUpsertCommands
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 공고 목록 원문을 파싱하고 DB 쓰기 전 준비 결과로 변환한다. */
@Service
class BidNoticeListSourcePayloadPreparationService(
    private val parser: NaraBidNoticeListPayloadParser,
    private val clock: Clock,
) {
    fun prepare(
        sourcePayload: BidNoticeListSourcePayloadResult,
        expectedBusinessType: BidType,
    ): BidNoticeListSourcePayloadPreparedResult {
        val parseResult = parser.parse(sourcePayload.payloadJson, expectedBusinessType)
        val processedAt = OffsetDateTime.now(clock)
        val batchFailure = parseResult.batchFailure
        if (batchFailure != null) {
            return BidNoticeListSourcePayloadPreparedResult.BatchFailure(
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
        val upsertCommands =
            try {
                parseResult.parsedItems.toUpsertCommands().consolidateBySourceVersion()
            } catch (exception: BidNoticeSourceVersionConflictException) {
                throw NaraSourcePayloadJobPermanentException(
                    "공고 목록 원문 안에 같은 버전의 서로 다른 공고가 있습니다. " +
                        "sourcePayloadId=${sourcePayload.id}, cause=${exception.message}",
                )
            }

        return BidNoticeListSourcePayloadPreparedResult.Page(
            sourcePayloadId = sourcePayload.id,
            itemCount = sourcePayload.itemCount,
            processedAt = processedAt,
            collectionRunId = sourcePayload.collectionRunId,
            collectionOperation = sourcePayload.collectionOperation,
            parseResult = parseResult,
            upsertCommands = upsertCommands,
        )
    }

    private companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
