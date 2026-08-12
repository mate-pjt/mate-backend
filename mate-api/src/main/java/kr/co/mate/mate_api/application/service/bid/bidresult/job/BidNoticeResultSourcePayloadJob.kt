package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFinalizationContextPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobHandler
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/** 낙찰 결과 Job에 공통 timeout, retry와 recovery 설정을 적용한다. */
@Component
class BidNoticeResultSourcePayloadJobPolicy(
    properties: SourcePayloadProperties,
) : NaraSourcePayloadJobPolicy {
    override val payloadType = NaraSourcePayloadType.BID_RESULT
    override val processingTimeout: Duration = properties.processingTimeout
    override val retryDelay: Duration = properties.retryDelay
    override val maxProcessingAttempts: Int = properties.maxProcessingAttempts
    override val recoveryBatchSize: Int = properties.recoveryBatchSize
}

/** transaction 밖에서 준비한 낙찰 결과 한 page와 원문 snapshot이다. */
data class BidNoticeResultSourcePayloadPreparedResult(
    val sourcePayloadId: Long,
    val sourceItemCount: Int,
    val page: BidNoticeResultPagePreparationResult.Page,
    val processedAt: OffsetDateTime,
) : NaraSourcePayloadJobPreparedResult {
    override val payloadType = NaraSourcePayloadType.BID_RESULT
}

/** 원문 한 page의 조회·정규화와 token 기반 finalizer를 공통 coordinator에 연결한다. */
@Service
class BidNoticeResultSourcePayloadJobHandler(
    private val sourcePort: BidNoticeResultSourcePayloadPort,
    private val contextPort: BidNoticeResultFinalizationContextPort,
    private val preparationService: BidNoticeResultPagePreparationService,
    private val finalizer: BidNoticeResultSourcePayloadJobFinalizer,
    private val clock: Clock,
) : NaraSourcePayloadJobHandler {
    override val payloadType = NaraSourcePayloadType.BID_RESULT

    override fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult {
        val source = sourcePort.findByProcessingJobId(claim.jobId) ?: permanent("BID_RESULT Job과 연결된 원문이 없습니다.")
        validateClaim(claim, source)
        val target = source.collectionTargetId?.let { contextPort.findTarget(it) ?: permanent("BID_RESULT direct target이 없습니다.") }
        val prepared =
            preparationService.prepare(
                BidNoticeResultPagePreparationContext(
                    sourcePayloadId = source.id,
                    sourceOperation = source.sourceOperation,
                    businessType = source.businessType,
                    requestScope = source.requestScope,
                    requestedPageNo = source.pageNo,
                    requestedNumOfRows = source.requestParams.requiredPositiveInt(NUM_OF_ROWS),
                    fetchedAt = source.fetchedAt,
                    requestedBidNoticeNo = target?.bidNoticeNo,
                    requestedBidNoticeOrder = target?.bidNoticeOrder,
                    requestedBidClassificationNo = target?.bidClassificationNo,
                    requestedRebidNo = target?.rebidNo,
                ),
                source.payloadJson,
            )
        val page =
            when (prepared) {
                is BidNoticeResultPagePreparationResult.Page -> prepared
                is BidNoticeResultPagePreparationResult.BatchFailure ->
                    permanent("BID_RESULT 원문 envelope를 정규화할 수 없습니다. code=${prepared.failure.errorCode}")
            }
        if (page.observation.succeededItemCount + page.observation.failedItemCount + page.observation.excludedItemCount !=
            source.itemCount
        ) {
            permanent("BID_RESULT 준비 건수와 원문 itemCount가 일치하지 않습니다.")
        }
        return BidNoticeResultSourcePayloadPreparedResult(source.id, source.itemCount, page, OffsetDateTime.now(clock))
    }

    override fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: NaraSourcePayloadJobPreparedResult,
    ): Boolean =
        finalizer.finalize(
            claim,
            preparedResult as? BidNoticeResultSourcePayloadPreparedResult
                ?: permanent("BID_RESULT handler가 다른 준비 결과를 받았습니다."),
        )

    private fun validateClaim(
        claim: NaraSourcePayloadJobClaimResult,
        source: BidNoticeResultSourcePayloadRecord,
    ) {
        if (
            claim.payloadType != NaraSourcePayloadType.BID_RESULT ||
            claim.requestKey != source.requestKey ||
            claim.collectionRunId != source.collectionRunId ||
            claim.collectionOperation != NaraCollectionRunOperation.BID_RESULT ||
            claim.pageNo != source.pageNo ||
            claim.itemCount != source.itemCount
        ) {
            permanent("BID_RESULT Job과 원문 연결 정보가 일치하지 않습니다. jobId=${claim.jobId}")
        }
        if (source.requestScope == BidNoticeResultRequestScope.WINDOW && source.collectionTargetId != null) {
            permanent("WINDOW BID_RESULT 원문에 direct target이 연결됐습니다.")
        }
        if (source.requestScope == BidNoticeResultRequestScope.BID_NOTICE && source.collectionTargetId == null) {
            permanent("BID_NOTICE BID_RESULT 원문에 direct target이 없습니다.")
        }
    }

    private fun JsonNode.requiredPositiveInt(name: String): Int {
        val node = path(name)
        val value = if (node.isIntegralNumber) node.intValue() else node.stringValueOrNull()?.toIntOrNull()
        return value?.takeIf { it > 0 } ?: permanent("requestParams.$name 값은 양의 정수여야 합니다.")
    }

    private fun JsonNode.stringValueOrNull(): String? = if (isString) stringValue() else null

    private fun permanent(message: String): Nothing = throw NaraSourcePayloadJobPermanentException(message)

    private companion object {
        const val NUM_OF_ROWS = "numOfRows"
    }
}
