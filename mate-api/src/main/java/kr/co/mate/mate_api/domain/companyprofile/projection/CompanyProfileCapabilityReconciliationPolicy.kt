package kr.co.mate.mate_api.domain.companyprofile.projection

/** capability current와 한 full report 후보를 비교한 순수 reconciliation 결과다. */
data class CompanyProfileCapabilityReconciliationPlan(
    val initialValues: List<CompanyProfileCapabilityCandidate>,
    val provenanceMatches: List<CompanyProfileCapabilityProvenanceMatch>,
    val changes: List<CompanyProfileCapabilityChange>,
)

/** canonical 값이 같아 effective 변경 없이 provenance만 추가할 capability 쌍이다. */
data class CompanyProfileCapabilityProvenanceMatch(
    val current: CompanyProfileCapabilityCurrent,
    val candidate: CompanyProfileCapabilityCandidate,
)

/** capability target 한 건의 typed ADD·UPDATE·REMOVE 후보다. */
data class CompanyProfileCapabilityChange(
    val action: CompanyProfileChangeAction,
    val current: CompanyProfileCapabilityCurrent?,
    val candidate: CompanyProfileCapabilityCandidate?,
    val expectedTargetVersion: Long,
) {
    init {
        require(
            (action == CompanyProfileChangeAction.ADD && current == null && candidate != null) ||
                (action == CompanyProfileChangeAction.UPDATE && current != null && candidate != null) ||
                (action == CompanyProfileChangeAction.REMOVE && current != null && candidate == null),
        ) { "Capability change action and values do not match" }
        require(expectedTargetVersion >= 0L) { "Capability expected target version must not be negative" }
    }
}

/** report는 빈 capability family만 초기 반영하고 이후 차이는 proposal 후보로 만든다. */
object CompanyProfileCapabilityReconciliationPolicy {
    /** amount null이 제거된 후보를 source key 단위로 비교하며 assessment year와 표시명은 변경 판단에서 제외한다. */
    fun reconcile(
        currentValues: List<CompanyProfileCapabilityCurrent>,
        candidates: List<CompanyProfileCapabilityCandidate>,
    ): CompanyProfileCapabilityReconciliationPlan {
        require(currentValues.distinctBy { it.key }.size == currentValues.size) { "Duplicate current capability key" }
        require(candidates.distinctBy { it.key }.size == candidates.size) { "Duplicate candidate capability key" }
        if (currentValues.isEmpty()) {
            return CompanyProfileCapabilityReconciliationPlan(candidates, emptyList(), emptyList())
        }

        val aggregateByKey = currentValues.associateBy { it.key }
        val currentByKey = currentValues.filter(CompanyProfileCapabilityCurrent::isActive).associateBy { it.key }
        val candidateByKey = candidates.associateBy { it.key }
        val provenance = mutableListOf<CompanyProfileCapabilityProvenanceMatch>()
        val changes = mutableListOf<CompanyProfileCapabilityChange>()
        (currentByKey.keys + candidateByKey.keys)
            .sortedWith(compareBy(CompanyProfileCapabilityKey::displayIndustryId, CompanyProfileCapabilityKey::normalizedSourceName))
            .forEach { key ->
                val current = currentByKey[key]
                val candidate = candidateByKey[key]
                when {
                    current == null ->
                        changes +=
                            CompanyProfileCapabilityChange(
                                CompanyProfileChangeAction.ADD,
                                null,
                                candidate,
                                aggregateByKey[key]?.version ?: 0L,
                            )

                    candidate == null ->
                        changes +=
                            CompanyProfileCapabilityChange(
                                CompanyProfileChangeAction.REMOVE,
                                current,
                                null,
                                current.version,
                            )
                    current.amountKrw.compareTo(candidate.amountKrw) == 0 &&
                        current.representativeLicense == candidate.representativeLicense ->
                        provenance += CompanyProfileCapabilityProvenanceMatch(current, candidate)

                    else ->
                        changes +=
                            CompanyProfileCapabilityChange(
                                CompanyProfileChangeAction.UPDATE,
                                current,
                                candidate,
                                current.version,
                            )
                }
            }
        return CompanyProfileCapabilityReconciliationPlan(emptyList(), provenance, changes)
    }
}
