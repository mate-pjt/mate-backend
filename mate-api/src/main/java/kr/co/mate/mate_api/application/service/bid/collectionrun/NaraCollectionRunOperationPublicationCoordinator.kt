package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationCompleteSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationFailureSaveResult
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceReadPort
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationProjectionPort
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeAlertEventDispatchService
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 수집 작업 종료와 검증된 공고별 실제 시도를 한 작업 단위에서 저장해 사용자 공개 여부에 반영한다.
 *
 * 같은 완료·실패 요청이 다시 와도 현재 저장된 실제 수집 기록을 다시 읽어 누락된 공개 처리와 보류 사건 전달을 보완한다.
 * 최초 시도 시각과 공개 시각은 한 번 기록되면 재처리나 이후 수집으로 바뀌지 않는다.
 */
@Service
class NaraCollectionRunOperationPublicationCoordinator(
    private val collectionRunPort: NaraCollectionRunPort,
    private val evidenceReadPort: BidNoticeUserPublicationEvidenceReadPort,
    private val projectionPort: BidNoticeUserPublicationProjectionPort,
    private val alertEventDispatchService: BidNoticeAlertEventDispatchService,
) {
    /**
     * 수집 작업을 완료로 저장한 뒤 같은 작업 단위에서 검증된 공고별 실제 시도를 사용자 공개 여부에 반영한다.
     *
     * 공고별 기록 확인이나 공개 처리에 실패하면 앞에서 저장한 작업 완료도 함께 취소된다. 이미 끝난 작업의 요청이 다시 와도
     * 실제 수집 기록을 다시 확인하며, 현재 공개된 공고가 있으면 보류 중인 사건도 전달한다.
     * 확인할 기록이 없다면 작업 완료 상태만 유지한다.
     *
     * @param command 완료할 수집 실행·작업과 완료 기준 시각
     * @return 원본 수집 장부가 확정한 작업·실행 상태와 중복 여부
     * @throws org.springframework.transaction.IllegalTransactionStateException 호출 전에 하나로 묶인 데이터베이스 작업이 시작되지 않은 경우
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun completeAndProject(command: NaraCollectionRunOperationCompleteSaveCommand): NaraCollectionRunOperationCompleteSaveResult {
        // 먼저 수집 작업을 완료로 저장해 뒤 단계가 끝난 작업의 기록만 읽게 한다.
        val result = collectionRunPort.completeOperation(command)

        // 같은 요청이 다시 온 경우에도 현재 수집 실행과 작업에 연결된 공고별 실제 시도 기록을 다시 확인한다.
        projectVerifiedEvidence(command.collectionRunId, command.operation)
        return result
    }

    /**
     * 작업 실패와 후속 작업 종료를 원본 장부에 확정한 뒤 실제 시도 근거가 있는 공고만 사용자 공개 조건에 반영한다.
     *
     * 작업 전체의 실패만 있고 공고별 실제 시도 기록이 없으면 공개 여부를 바꾸지 않는다. 기록 확인이나 공개 처리에 실패하면
     * 작업 실패와 후속 작업 종료도 함께 취소되며, 같은 실패 요청이 다시 와도 현재 저장된 기록과 보류 사건을 다시 확인한다.
     *
     * @param command 실패한 수집 실행·작업, 안전한 오류 요약과 실패 기준 시각
     * @return 원본 수집 장부가 확정한 실패·후속 종료 상태와 중복 여부
     * @throws org.springframework.transaction.IllegalTransactionStateException 호출 전에 하나로 묶인 데이터베이스 작업이 시작되지 않은 경우
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun failAndProject(command: NaraCollectionRunOperationFailureSaveCommand): NaraCollectionRunOperationFailureSaveResult {
        // 작업 실패와 후속 작업 종료를 먼저 저장해 실제로 끝난 작업 범위의 기록만 뒤에서 확인한다.
        val result = collectionRunPort.failOperation(command)

        // 작업 전체의 실패를 공고별 시도로 간주하지 않고, 요청한 작업에 직접 연결된 공고별 실제 종료 기록만 확인한다.
        projectVerifiedEvidence(command.collectionRunId, command.operation)
        return result
    }

    /** 검증된 공고별 수집 기록으로 공개 여부를 반영하고, 현재 공개된 공고의 보류 사건을 같은 작업에서 전달한다. */
    private fun projectVerifiedEvidence(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ) {
        val facts = evidenceReadPort.findFacts(collectionRunId, operation)
        if (facts.isEmpty()) return
        val publishedNoticeIds = projectionPort.project(facts)
        if (publishedNoticeIds.isNotEmpty()) {
            alertEventDispatchService.dispatchPublishedNotices(publishedNoticeIds)
        }
    }
}
