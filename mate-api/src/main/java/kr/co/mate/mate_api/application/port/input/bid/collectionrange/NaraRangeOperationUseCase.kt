package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureResult
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** 원래 요청과 처리권에 속한 단계 identity다. 조회 범위나 새로운 실행을 입력받지 않는다. */
data class NaraRangeOperationCommand(
    val requestId: Long,
    val targetId: Long,
    val ownership: NaraRangeWriteOwnership,
    val operation: NaraCollectionRunOperation,
)

/** 외부에 안전한 오류 요약과 동일 단계 identity다. HTTP 오류를 정상 빈 응답으로 바꾸지 않는다. */
data class NaraRangeOperationFailureCommand(
    val identity: NaraRangeOperationCommand,
    val errorCode: String,
    val errorMessage: String,
)

/** 상세 포함 시도의 같은 처리권 아래 단계 완료·실패를 기존 수집 장부에 반영한다. */
interface NaraRangeOperationUseCase {
    /**
     * 실제 원문/대상 종료 근거를 검산해 등록 단계를 확정한다.
     * @param command 기존 request/target와 claim 처리권, 실제 등록 단계다.
     * @return 기존 완료 집계와 중복 여부다. 개별 단계 완료가 attempt 전체 성공을 뜻하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException identity·목적·owner·상태·근거 오류는 전체 rollback한다.
     */
    fun complete(command: NaraRangeOperationCommand): NaraCollectionRunOperationCompleteResult

    /**
     * 해당 단계의 실패만 닫고 의존하지 않는 다른 상세는 진행 가능하게 둔다.
     * @param command 원래 단계 identity와 안전한 오류 코드/메시지다.
     * @return 저장된 단계·실행 상태와 함께 중단된 의존 단계 목록이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 잘못된 identity·오류 문자열·현재 처리권은 거절한다.
     */
    fun fail(command: NaraRangeOperationFailureCommand): NaraCollectionRunOperationFailureResult
}
