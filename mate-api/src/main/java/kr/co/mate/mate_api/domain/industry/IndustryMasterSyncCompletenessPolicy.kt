package kr.co.mate.mate_api.domain.industry

/** 한 FULL 회차의 불변 페이지와 기본 코드가 전체 집합의 증거가 되는지 판단한다. */
object IndustryMasterSyncCompletenessPolicy {
    /**
     * 페이지 범위·항목 수·기본 코드 유일성을 검산한다. 전체 0건은 대량 삭제 근거로 허용하지 않는다.
     * @param totalCount page1에 고정한 원천 전체 항목 수. null이면 아직 page1이 없다.
     * @param rows 페이지당 요청 수
     * @param pages 같은 회차의 페이지별 현재 처리 결과
     * @return 대기/차단/준비 완료와 기본 구조 오류 위치 수. 미검산이면 수는 null이다.
     */
    fun evaluate(
        totalCount: Int?,
        rows: Int,
        pages: List<IndustrySyncPageEvidence>,
    ): IndustrySyncCompletenessResult {
        require(rows in 1..999)
        if (totalCount == null) return IndustrySyncCompletenessResult("INCOMPLETE", null)
        require(totalCount >= 0)
        val expected = maxOf(1L, (totalCount.toLong() + rows - 1) / rows).toInt()
        if (pages.any { it.pageNo !in 1..expected } || pages.map { it.pageNo }.distinct().size != pages.size) {
            return IndustrySyncCompletenessResult("BLOCKED", 1)
        }
        if (pages.size < expected || pages.any { it.pending }) return IndustrySyncCompletenessResult("INCOMPLETE", null)
        // 구조 오류와 기본 오류가 같은 항목을 가리켜도 위치를 한 번만 센다. 빈 페이지에 가상 item을 만들지 않는다.
        val unresolved = mutableSetOf<Pair<Int, Int>>()
        var structuralFailure = totalCount == 0
        pages.forEach { page ->
            val wanted = if (page.pageNo == expected) totalCount - rows * (expected - 1) else rows
            val malformed =
                page.totalCount != totalCount ||
                    page.numOfRows != rows ||
                    page.itemCount != wanted ||
                    page.batchFailed
            if (page.failed) structuralFailure = true
            if (malformed) {
                structuralFailure = true
                (0 until page.itemCount).forEach { unresolved += page.pageNo to it }
            }
            page.basicFailureIndexes.forEach { unresolved += page.pageNo to it }
        }
        val codePositions =
            pages.flatMap { page ->
                page.codes.zip(page.codeItemIndexes).map { (code, index) ->
                    code to
                        (page.pageNo to index)
                }
            }
        codePositions
            .groupBy { it.first }
            .values
            .filter { it.size > 1 }
            .flatten()
            .forEach { unresolved += it.second }
        val blocked = structuralFailure || unresolved.isNotEmpty() || codePositions.size != totalCount
        return IndustrySyncCompletenessResult(if (blocked) "BLOCKED" else "READY", unresolved.size)
    }
}

/** DB/JSON 형식과 독립적인 한 페이지의 검산 근거. codes는 기본 정보 유효 항목의 코드다. */
data class IndustrySyncPageEvidence(
    val pageNo: Int,
    val numOfRows: Int,
    val totalCount: Int,
    val itemCount: Int,
    val codes: List<String>,
    val pending: Boolean = false,
    val failed: Boolean = false,
    val batchFailed: Boolean = false,
    val basicFailureIndexes: Set<Int> = emptySet(),
    val codeItemIndexes: List<Int> = codes.indices.toList(),
)

/** READY는 게시 전 검산 단계의 내부 결과다. 외부 runStatus로 직렬화하지 않는다. */
data class IndustrySyncCompletenessResult(
    val status: String,
    val unresolvedItemCount: Int?,
)
