package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/**
 * Airflow가 나라장터 수집 실행 묶음을 생성할 때 사용하는 application 진입점이다.
 */
interface NaraCollectionRunCreateUseCase {
    /**
     * 같은 collectionRunKey가 이미 있으면 기존 수집 실행 묶음을 반환하고, 없으면 새로 만든다.
     * @param command 실행 범위·작업 목록과 optional V1 완료 증거 계획이다.
     * @return 실제 수락한 immutable coveragePlan을 포함하며 legacy에는 null이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException opt-in 계획의 입력 오류는 400, 같은 key의 계획·범위·작업 변경은 409다.
     */
    fun create(command: NaraCollectionRunCreateCommand): NaraCollectionRunCreateResult
}
