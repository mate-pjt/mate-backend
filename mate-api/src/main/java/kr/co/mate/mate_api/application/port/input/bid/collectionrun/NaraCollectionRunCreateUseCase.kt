package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/**
 * Airflow가 나라장터 수집 실행 묶음을 생성할 때 사용하는 application 진입점이다.
 */
interface NaraCollectionRunCreateUseCase {
    /**
     * 같은 collectionRunKey가 이미 있으면 기존 수집 실행 묶음을 반환하고, 없으면 새로 만든다.
     */
    fun create(command: NaraCollectionRunCreateCommand): NaraCollectionRunCreateResult
}
