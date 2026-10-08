package kr.co.mate.mate_api.application.port.out.industry.result

/**
 * DB 저장 계층이 application service로 돌려주는 업종 마스터 저장 결과다.
 *
 * soft-delete된 같은 code가 있으면 자동 복구하지 않고 skippedDeletedCount로 집계한다.
 */
data class IndustryMasterSaveResult(
    val requestedCount: Int,
    val insertedCount: Int,
    val updatedCount: Int,
    val skippedDeletedCount: Int,
    /** 관계 동기화를 이어갈 수 있도록 실제 저장·갱신된 active 업종 코드만 제공한다. */
    val savedIndustryCodes: List<String> = emptyList(),
    val skippedStaleCount: Int = 0,
) {
    companion object {
        fun empty(): IndustryMasterSaveResult =
            IndustryMasterSaveResult(
                requestedCount = 0,
                insertedCount = 0,
                updatedCount = 0,
                skippedDeletedCount = 0,
            )
    }
}
