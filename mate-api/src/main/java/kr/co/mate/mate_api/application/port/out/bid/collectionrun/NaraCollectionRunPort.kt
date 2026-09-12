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
     * 명시적 BACKFILL 계획은 접수 transaction에서 선택 그룹의 관리 범위도 등록하며 이후 실행 실패로 삭제하지 않는다.
     * @param command 실행 범위와 선택한 작업, 선택적인 불변 목록 증거 계획이다.
     * @return 신규 실행 또는 이미 수락한 동일 요청의 저장 결과다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 명시적 증거 계획의 동일 키 입력이 달라지면 NCC002로 거절한다.
     */
    fun saveIfAbsent(command: NaraCollectionRunSaveCommand): NaraCollectionRunSaveResult

    /**
     * 수집 실행 안의 특정 작업을 완료 처리한다.
     * @param command 완료할 작업과 서버 기준 완료 시각이다.
     * @return 저장된 완료 상태이며 이미 완료된 요청은 기존 확정 결과를 재사용한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 명시적 목록 증거가 미완료·잘못된 상태이면 NCC004/NCC005로 거절한다.
     */
    fun completeOperation(command: NaraCollectionRunOperationCompleteSaveCommand): NaraCollectionRunOperationCompleteSaveResult

    /**
     * 작업 실패와 그 뒤에 등록된 작업의 중단 상태를 원자적으로 확정한다.
     * @param command 실패할 작업과 서버 기준 실패 시각, 외부에 안전한 오류 정보다.
     * @return 확정된 실패 상태이며 중복 실패는 첫 확정 시각과 이미 인증된 그룹 근거를 보존한다.
     * 명시적 목록 증거 계획에서는 실패 확정 당시 조회·저장을 모두 마친 그룹만 같은 transaction에 기록한다.
     */
    fun failOperation(command: NaraCollectionRunOperationFailureSaveCommand): NaraCollectionRunOperationFailureSaveResult
}
