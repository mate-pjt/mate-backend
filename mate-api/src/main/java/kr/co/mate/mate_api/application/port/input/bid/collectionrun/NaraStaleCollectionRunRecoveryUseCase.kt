package kr.co.mate.mate_api.application.port.input.bid.collectionrun

/** 파이프라인이 끝내지 못하고 남긴 수집 실행을 실패로 닫아 묶인 공고를 풀어 준다. */
fun interface NaraStaleCollectionRunRecoveryUseCase {
    /** @return 이번 실행에서 실패로 닫으려고 시도한 작업 수 */
    fun recover(): Int
}
