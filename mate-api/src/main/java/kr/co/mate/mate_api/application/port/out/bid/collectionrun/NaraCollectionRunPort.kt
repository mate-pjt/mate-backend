package kr.co.mate.mate_api.application.port.out.bid.collectionrun

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationCompleteSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationFailureSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult

/**
 * 나라장터 수집 실행 묶음 저장을 담당하는 persistence port다.
 */
interface NaraCollectionRunPort {
    /** 같은 collectionRunKey의 생성 흐름을 현재 transaction 동안 직렬화한다. */
    fun lockCollectionRunKey(collectionRunKey: String)

    /**
     * collectionRunKey 기준으로 수집 실행 묶음을 멱등 저장한다.
     */
    fun saveIfAbsent(command: NaraCollectionRunSaveCommand): NaraCollectionRunSaveResult

    /**
     * 수집 실행 안의 특정 작업을 완료 처리한다.
     */
    fun completeOperation(command: NaraCollectionRunOperationCompleteSaveCommand): NaraCollectionRunOperationCompleteSaveResult

    /** 작업 실패와 그 뒤에 등록된 작업의 중단 상태를 원자적으로 확정한다. */
    fun failOperation(command: NaraCollectionRunOperationFailureSaveCommand): NaraCollectionRunOperationFailureSaveResult
}
