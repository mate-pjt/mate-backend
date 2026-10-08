package kr.co.mate.mate_api.domain.industry

/** 검증된 전체 관계 관측을 현재 집합과 비교한다. 과거 행을 수정하거나 삭제된 근거를 되살리지 않는다. */
object IndustryInclusionRelationSetPolicy {
    /**
     * 같은 쌍의 이름 충돌과 출처를 검증하고 유지·추가·의미 변경·누락 차이를 만든다.
     * @param observations 같은 FULL 회차의 모든 항목에서 관측한 방향 쌍. 빈 항목이 다른 항목의 관측을 지우지 않는다.
     * @param active 현재 유효 관계. 같은 pair의 live 행은 하나여야 한다.
     * @param unavailableSources 존재하지 않거나 soft-delete된 제한 업종 코드
     * @param unverifiedDeletedPairs 검증 완료 회차에서 삭제됐다는 근거가 없는 deleted-only 쌍
     * @return 차단 사유가 있으면 변경 목록은 전부 비운다. unchanged 행은 기존 id를 그대로 유지한다.
     */
    fun compare(
        observations: List<IndustryRelationObservation>,
        active: List<IndustryActiveRelation>,
        unavailableSources: Set<String>,
        unverifiedDeletedPairs: Set<Pair<String, String>>,
    ): IndustryRelationSetChange {
        if (active.map { it.pair }.distinct().size != active.size) return IndustryRelationSetChange(blocked = true)
        val selected = linkedMapOf<Pair<String, String>, IndustryRelationObservation>()
        val observationsByPair = observations.groupBy { it.pair }
        val deferred = mutableSetOf<IndustryRelationItemPosition>()
        for (observation in observations.sortedWith(compareBy({ it.pageNo }, { it.itemIndex }, { it.groupIndex }))) {
            if (observation.sourceCode in unavailableSources || observation.sourceCode == observation.includedCode) {
                deferred += observation.itemPosition
            }
            val prior = selected[observation.pair]
            if (prior != null && (prior.sourceName != observation.sourceName || prior.includedName != observation.includedName)) {
                observationsByPair.getValue(observation.pair).forEach { deferred += it.itemPosition }
            }
            selected.putIfAbsent(observation.pair, observation)
        }
        val current = active.associateBy { it.pair }
        observations.filter { it.pair !in current && it.pair in unverifiedDeletedPairs }.forEach { deferred += it.itemPosition }
        if (deferred.isNotEmpty()) return IndustryRelationSetChange(blocked = true, deferredItems = deferred)
        val added = selected.values.filter { it.pair !in current }
        val updated = selected.values.filter { current[it.pair]?.includedName?.let { name -> name != it.includedName } == true }
        val deactivated = active.filter { it.pair !in selected }
        return IndustryRelationSetChange(false, added, updated, deactivated)
    }
}

/** 같은 쌍이 여러 페이지에 있으면 가장 앞선 실제 위치를 신규 행의 원문 근거로 사용한다. */
data class IndustryRelationObservation(
    val sourceCode: String,
    val sourceName: String,
    val includedCode: String,
    val includedName: String,
    val sourcePayloadId: Long,
    val pageNo: Int,
    val itemIndex: Int,
    val groupIndex: Int,
    val sequenceNo: Int,
) {
    val pair: Pair<String, String> = sourceCode to includedCode
    val itemPosition: IndustryRelationItemPosition = IndustryRelationItemPosition(sourcePayloadId, itemIndex)
}

/** 여러 관계 오류가 있어도 한 번만 세는 불변 원문 안의 항목 위치. */
data class IndustryRelationItemPosition(
    val sourcePayloadId: Long,
    val itemIndex: Int,
)

/** 기존 관계의 식별자와 변경 판단에 필요한 의미만 읽은 값이다. */
data class IndustryActiveRelation(
    val id: Long,
    val sourceCode: String,
    val includedCode: String,
    val includedName: String,
) {
    val pair: Pair<String, String> = sourceCode to includedCode
}

/** updated는 의미 변경 쌍 수이며 그로 닫히는 옛 행을 deactivated에 중복 포함하지 않는다. */
data class IndustryRelationSetChange(
    val blocked: Boolean,
    val added: List<IndustryRelationObservation> = emptyList(),
    val updated: List<IndustryRelationObservation> = emptyList(),
    val deactivated: List<IndustryActiveRelation> = emptyList(),
    val deferredItems: Set<IndustryRelationItemPosition> = emptySet(),
)
