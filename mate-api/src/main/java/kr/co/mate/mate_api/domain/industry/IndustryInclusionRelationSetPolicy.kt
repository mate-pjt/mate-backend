package kr.co.mate.mate_api.domain.industry

/** 같은 회차의 방향 pair를 격리하고 정상 집합만 현재 관계와 대조한다. */
object IndustryInclusionRelationSetPolicy {
    /**
     * 정상 pair의 추가·이름 변경을 만들고, 오류가 전혀 없을 때만 관측 부재를 비활성화한다.
     * @param observations 중복을 합치기 전 모든 정상 그룹 위치. 대표 근거는 page→item→group의 첫 위치다.
     * @param active 현재 유효 관계. 같은 pair의 live 행은 하나여야 한다.
     * @param unavailableSources 존재하지 않거나 삭제된 제한 업종 코드
     * @param unverifiedDeletedPairs 가장 최근 삭제의 게시 근거가 입증되지 않은 deleted-only pair
     * @param deferredPairs 파서가 양끝을 식별한 실패 pair. 다른 위치의 정상 관측으로 우회할 수 없다.
     * @param deferredItems 파서 오류가 있는 서로 다른 raw/item 위치. 양끝을 모르는 오류도 포함한다.
     * @return DB 중복 모순 또는 보류만 있고 정상 pair가 없으면 blocked다. 정상 변경 0건도 부분 게시할 수 있다.
     * acceptedPairCount는 INSERT 수가 아닌 채택한 고유 방향 pair 수이며 DB 내부 모순이면 null이다.
     */
    fun compare(
        observations: List<IndustryRelationObservation>,
        active: List<IndustryActiveRelation>,
        unavailableSources: Set<String>,
        unverifiedDeletedPairs: Set<Pair<String, String>>,
        deferredPairs: Set<Pair<String, String>> = emptySet(),
        deferredItems: Set<IndustryRelationItemPosition> = emptySet(),
    ): IndustryRelationSetChange {
        if (active.map { it.pair }.distinct().size != active.size) return IndustryRelationSetChange(blocked = true)
        val current = active.associateBy { it.pair }
        val selected = linkedMapOf<Pair<String, String>, IndustryRelationObservation>()
        val failures = mutableListOf<IndustryRelationDeferral>()
        // 이름 충돌은 pair의 모든 근거를 격리하고, 서로 무관한 pair의 정상 관측은 보존한다.
        observations
            .sortedWith(compareBy({ it.pageNo }, { it.itemIndex }, { it.groupIndex }))
            .groupBy { it.pair }
            .forEach { (pair, positions) ->
                val names = positions.map { it.sourceName to it.includedName }.distinct()
                val reason =
                    when {
                        names.size > 1 -> IndustryRelationDeferralReason.RELATION_PAIR_NAME_CONFLICT
                        pair in deferredPairs -> IndustryRelationDeferralReason.RELATION_PAIR_DEFERRED
                        pair.first in unavailableSources -> IndustryRelationDeferralReason.SOURCE_INDUSTRY_UNAVAILABLE
                        pair !in current && pair in unverifiedDeletedPairs -> IndustryRelationDeferralReason.UNVERIFIED_RELATION_DELETION
                        pair.first == pair.second -> IndustryRelationDeferralReason.RELATION_PAIR_DEFERRED
                        else -> null
                    }
                if (reason != null) {
                    positions.forEach { failures += IndustryRelationDeferral(it, reason) }
                } else {
                    selected[pair] = positions.first()
                }
            }
        val allDeferred = deferredItems + failures.map { it.observation.itemPosition }
        val partial = allDeferred.isNotEmpty() || deferredPairs.isNotEmpty()
        val blocked = partial && selected.isEmpty()
        // 일부 관계를 해석하지 못한 회차는 관측 부재를 삭제 근거로 사용할 수 없다.
        return IndustryRelationSetChange(
            blocked = blocked,
            added = if (blocked) emptyList() else selected.values.filter { it.pair !in current },
            updated =
                if (blocked) {
                    emptyList()
                } else {
                    selected.values.filter { observation ->
                        val previous = current[observation.pair]
                        previous != null && previous.includedName != observation.includedName
                    }
                },
            deactivated = if (partial || blocked) emptyList() else active.filter { it.pair !in selected },
            deferredItems = allDeferred,
            acceptedPairCount = selected.size,
            deferrals = failures,
        )
    }
}

/** 같은 pair가 반복되면 가장 앞선 실제 위치와 그 위치의 순번을 신규 행의 근거로 사용한다. */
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

/** 여러 그룹/필드 오류가 있어도 한 번만 세는 불변 원문 안의 항목 위치. */
data class IndustryRelationItemPosition(
    val sourcePayloadId: Long,
    val itemIndex: Int,
)

/** 정책이 보류한 실제 관측 위치와 이유. 원문/이름은 저장 오류로 복제하지 않는다. */
data class IndustryRelationDeferral(
    val observation: IndustryRelationObservation,
    val reason: IndustryRelationDeferralReason,
)

/** 관계 집합 대조가 소유하는 pair 격리 이유. 저장 분류로의 변환은 application이 담당한다. */
enum class IndustryRelationDeferralReason {
    RELATION_PAIR_NAME_CONFLICT,
    RELATION_PAIR_DEFERRED,
    SOURCE_INDUSTRY_UNAVAILABLE,
    UNVERIFIED_RELATION_DELETION,
}

/** 기존 관계의 식별자와 변경 판단에 필요한 의미만 읽은 값이다. */
data class IndustryActiveRelation(
    val id: Long,
    val sourceCode: String,
    val includedCode: String,
    val includedName: String,
) {
    val pair: Pair<String, String> = sourceCode to includedCode
}

/** updated는 의미 변경 pair 수다. 그로 닫히는 옛 행은 deactivated에 중복 포함하지 않는다. */
data class IndustryRelationSetChange(
    val blocked: Boolean,
    val added: List<IndustryRelationObservation> = emptyList(),
    val updated: List<IndustryRelationObservation> = emptyList(),
    val deactivated: List<IndustryActiveRelation> = emptyList(),
    val deferredItems: Set<IndustryRelationItemPosition> = emptySet(),
    val acceptedPairCount: Int? = null,
    val deferrals: List<IndustryRelationDeferral> = emptyList(),
)
