package kr.co.mate.mate_api.application.port.input.industry.result

/**
 * 업종 마스터 저장 결과다.
 *
 * bulk 저장은 여러 업종을 한 번에 처리하므로 단순 성공/실패가 아니라
 * 요청, 신규 저장, 기존 값 갱신, soft-delete로 인한 skip 건수를 함께 반환한다.
 */
data class IndustryMasterUpsertResult(
    val requestedCount: Int,
    val insertedCount: Int,
    val updatedCount: Int,
    val skippedDeletedCount: Int,
    val skippedStaleCount: Int = 0,
) {
    companion object {
        /**
         * 저장할 업종이 없을 때 사용하는 0건 결과다.
         */
        fun empty(): IndustryMasterUpsertResult =
            IndustryMasterUpsertResult(
                requestedCount = 0,
                insertedCount = 0,
                updatedCount = 0,
                skippedDeletedCount = 0,
            )
    }
}
