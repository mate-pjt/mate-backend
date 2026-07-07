package kr.co.mate.mate_api.application.port.out.bid.collectionrun.result

/**
 * 수집 실행과 공고 연결 기록 저장 결과다.
 */
data class NaraCollectionRunNoticeRecordResult(
    val requestedCount: Int,
    val recordedCount: Int,
) {
    companion object {
        val EMPTY =
            NaraCollectionRunNoticeRecordResult(
                requestedCount = 0,
                recordedCount = 0,
            )
    }
}
