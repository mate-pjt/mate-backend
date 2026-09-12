package kr.co.mate.mate_api.application.service.bid.purchaseitem.job

import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemFinalizeCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.purchaseitem.parser.NaraBidNoticePurchaseItemPayloadParser
import kr.co.mate.mate_api.application.service.bid.purchaseitem.parser.PurchaseItemEnvelopeException
import kr.co.mate.mate_api.application.service.bid.purchaseitem.parser.PurchaseItemParseResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobHandler
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobWriteGuard
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/** 구매품목 Job에 기존 공통 timeout, retry와 recovery 설정을 적용한다. */
@Component
class BidNoticePurchaseItemSourcePayloadJobPolicy(
    properties: SourcePayloadProperties,
) : NaraSourcePayloadJobPolicy {
    override val payloadType = NaraSourcePayloadType.PURCHASE_ITEM
    override val processingTimeout: Duration = properties.processingTimeout
    override val retryDelay: Duration = properties.retryDelay
    override val maxProcessingAttempts: Int = properties.maxProcessingAttempts
    override val recoveryBatchSize: Int = properties.recoveryBatchSize
}

/** transaction 밖에서 준비한 구매품목 페이지의 target별 결과다. */
data class BidNoticePurchaseItemPreparedResult(
    val sourcePayloadId: Long,
    val sourceItemCount: Int,
    val parsed: PurchaseItemParseResult,
    val directTargetId: Long?,
    val processedAt: OffsetDateTime,
) : NaraSourcePayloadJobPreparedResult {
    override val payloadType = NaraSourcePayloadType.PURCHASE_ITEM
}

/** 구매품목 원문 조회·파싱과 token 기반 finalizer를 공통 coordinator에 연결한다. */
@Service
class BidNoticePurchaseItemSourcePayloadJobHandler(
    private val sourcePort: BidNoticePurchaseItemSourcePayloadPort,
    private val collectionPort: BidNoticePurchaseItemCollectionPort,
    private val parser: NaraBidNoticePurchaseItemPayloadParser,
    private val finalizer: BidNoticePurchaseItemSourcePayloadJobFinalizer,
    private val clock: Clock,
) : NaraSourcePayloadJobHandler {
    override val payloadType = NaraSourcePayloadType.PURCHASE_ITEM

    override fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult {
        val source =
            sourcePort.findByProcessingJobId(claim.jobId)
                ?: permanent("구매품목 Job과 연결된 원문을 찾을 수 없습니다. jobId=${claim.jobId}")
        if (source.requestKey != claim.requestKey ||
            source.collectionRunId != claim.collectionRunId ||
            source.businessType != claim.businessType
        ) {
            permanent("구매품목 Job과 원문 연결 정보가 일치하지 않습니다. jobId=${claim.jobId}")
        }
        val targets = collectionPort.findTargets(source.collectionRunId, source.businessType)
        val parsed =
            try {
                parser.parse(source.payloadJson, source.businessType, source.queryType, targets, source.collectionTargetId)
            } catch (exception: PurchaseItemEnvelopeException) {
                throw NaraSourcePayloadJobPermanentException(exception.message ?: "구매품목 원문 페이지를 해석할 수 없습니다.")
            }
        if (parsed.itemCount != source.itemCount) permanent("접수 시 계산한 구매품목 itemCount와 parser 결과가 일치하지 않습니다.")
        return BidNoticePurchaseItemPreparedResult(
            source.id,
            source.itemCount,
            parsed,
            source.collectionTargetId,
            OffsetDateTime.now(clock),
        )
    }

    override fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: NaraSourcePayloadJobPreparedResult,
    ): Boolean =
        finalizer.finalize(
            claim,
            preparedResult as? BidNoticePurchaseItemPreparedResult
                ?: permanent("구매품목 handler가 다른 준비 결과를 받았습니다."),
        )

    private fun permanent(message: String): Nothing = throw NaraSourcePayloadJobPermanentException(message)
}

/** 현재 token 소유권을 확인한 worker만 staging, target outcome과 Job 상태를 함께 확정한다. */
@Service
class BidNoticePurchaseItemSourcePayloadJobFinalizer(
    private val sourcePort: BidNoticePurchaseItemSourcePayloadPort,
    private val jobPort: NaraSourcePayloadProcessingJobPort,
    private val writeGuard: NaraSourcePayloadJobWriteGuard,
) {
    /**
     * 상위 owner와 실제 job을 잠근 뒤 구매품목 대상 결과와 job 종료를 함께 저장한다.
     * @param claim 원래 worker token과 bound owner다.
     * @param prepared 잠금 밖에서 해석한 전용 원문 결과다.
     * @return token이 끝났으면 false, 현재 처리권으로 저장했으면 true다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 처리권·원문 불일치는 전체 rollback한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        prepared: BidNoticePurchaseItemPreparedResult,
    ): Boolean {
        val guard = writeGuard.beginOwned(claim) ?: return false
        val actual = jobPort.findClaimForUpdate(claim.jobId, claim.processingToken) ?: return false
        writeGuard.verifyLockedClaim(guard, actual, claim.processingToken)
        writeGuard.verifyDetailPrepared(guard, prepared.payloadType, prepared.sourcePayloadId)
        val finalized =
            sourcePort.finalize(
                PurchaseItemFinalizeCommand(
                    prepared.sourcePayloadId,
                    prepared.processedAt,
                    prepared.parsed.rows,
                    prepared.parsed.failures,
                    prepared.parsed.excludedCount,
                    prepared.directTargetId,
                ),
            )
        val itemCount = finalized.succeededCount + finalized.failedCount + finalized.excludedCount
        if (itemCount != prepared.sourceItemCount) permanent("구매품목 처리 건수 등식이 원문 itemCount와 일치하지 않습니다.")
        val status =
            if (finalized.failedCount ==
                0
            ) {
                NaraSourcePayloadJobStatus.PROCESSED
            } else {
                NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
            }
        check(
            jobPort.complete(
                NaraSourcePayloadJobCompleteCommand(
                    claim.jobId,
                    claim.processingToken,
                    status,
                    itemCount,
                    finalized.succeededCount,
                    finalized.failedCount,
                    finalized.excludedCount,
                    prepared.processedAt,
                ),
            ),
        ) {
            "잠근 구매품목 Job을 완료할 수 없습니다. jobId=${claim.jobId}"
        }
        writeGuard.finish(guard)
        return true
    }

    private fun permanent(message: String): Nothing = throw NaraSourcePayloadJobPermanentException(message)
}
