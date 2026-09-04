package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditFailureReason
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.adminaudit.toAdminAuditContext
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountTechnicalFailureCommand
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountTechnicalFailureService
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureContext
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureHandler
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.springframework.stereotype.Service

/** 기초금액 원문 한 건의 처리가 최종 실패하면 해당 공고의 기초금액 수집 상태에도 실패를 반영한다. */
@Service
class BidNoticeBaseAmountSourcePayloadJobTerminalFailureHandler(
    private val sourcePayloadPort: BidNoticeBaseAmountSourcePayloadPort,
    private val manualCollectionPort: BidNoticeBaseAmountManualCollectionPort,
    private val operationPublicationCoordinator: NaraCollectionRunOperationPublicationCoordinator,
    private val technicalFailureService: BidNoticeBaseAmountTechnicalFailureService,
    private val auditRecorder: AdminAuditEventRecorder,
) : NaraSourcePayloadJobTerminalFailureHandler {
    override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BASE_AMOUNT

    override fun handle(context: NaraSourcePayloadJobTerminalFailureContext) {
        val saved =
            sourcePayloadPort.findByProcessingJobId(context.jobId)
                ?: permanentError("기초금액 최종 실패 Job과 연결된 원문을 찾을 수 없습니다. jobId=${context.jobId}")
        if (
            saved.processingJobId != context.jobId ||
            saved.requestKey != context.requestKey ||
            saved.collectionRunId != context.collectionRunId ||
            saved.collectionOperation != context.collectionOperation
        ) {
            permanentError(
                "기초금액 최종 실패 Job과 원문 연결 정보가 일치하지 않습니다. " +
                    "jobId=${context.jobId}, sourcePayloadId=${saved.id}",
            )
        }
        if (saved.requestScope == BidNoticeBaseAmountRequestScope.WINDOW) return

        val bidNoticeId =
            saved.targetBidNoticeId
                ?: permanentError("기초금액 단건 최종 실패 원문에 대상 공고 ID가 없습니다. sourcePayloadId=${saved.id}")
        val targetType =
            when (saved.sourceOperation) {
                BidNoticeBaseAmountSourceOperation.BASE_AMOUNT ->
                    BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT

                BidNoticeBaseAmountSourceOperation.A_VALUE ->
                    BidNoticeBaseAmountCollectionTargetType.A_VALUE
            }
        val manual =
            saved.manualCollectionRequestId?.let { requestId ->
                val locked =
                    manualCollectionPort.findByProcessingJobIdForUpdate(context.jobId)
                        ?: permanentError("최종 실패 Job과 연결된 수동 요청을 찾을 수 없습니다. jobId=${context.jobId}")
                if (locked.requestId != requestId || locked.collectionRunId != context.collectionRunId) {
                    permanentError("최종 실패 Job의 원문과 수동 요청 연결이 일치하지 않습니다. jobId=${context.jobId}")
                }
                locked
            }
        technicalFailureService.recordFailure(
            BidNoticeBaseAmountTechnicalFailureCommand(
                requestKey = context.requestKey,
                collectionRunId =
                    context.collectionRunId
                        ?: permanentError("기초금액 단건 최종 실패 Job에 Run ID가 없습니다. jobId=${context.jobId}"),
                bidNoticeId = bidNoticeId,
                targetType = targetType,
                failureSource = BidNoticeBaseAmountCollectionFailureSource.SOURCE_PAYLOAD_JOB,
                processingJobId = context.jobId,
                errorCode = context.errorCode,
                errorMessage = context.errorMessage,
            ),
        )
        manual?.let {
            check(
                manualCollectionPort.fail(
                    BidNoticeBaseAmountManualCollectionFailCommand(
                        requestId = it.requestId,
                        processingJobId = context.jobId,
                        errorCode = context.errorCode,
                        errorMessage = context.errorMessage,
                        completedAt = context.failedAt,
                    ),
                ),
            ) {
                "수동 수집 요청을 실패 상태로 저장할 수 없습니다. requestId=${it.requestId}, jobId=${context.jobId}"
            }
            // 원문 처리 실패와 공고별 실패 기록을 저장한 뒤 수집 작업 실패와 사용자 공개 여부를 함께 확정한다.
            operationPublicationCoordinator.failAndProject(
                NaraCollectionRunOperationFailureSaveCommand(
                    collectionRunId = it.collectionRunId,
                    operation = NaraCollectionRunOperation.BASE_AMOUNT,
                    errorCode = context.errorCode,
                    errorMessage = context.errorMessage,
                    failedAt = context.failedAt,
                ),
            )
            auditRecorder.recordTerminal(
                it.toAdminAuditContext(),
                AdminAuditResult.FAILED,
                AdminAuditFailureReason.SOURCE_JOB_TERMINAL_FAILED,
                context.failedAt,
            )
        }
    }

    private fun permanentError(message: String): Nothing = throw NaraSourcePayloadJobPermanentException(message)
}
