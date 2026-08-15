package kr.co.mate.mate_api.domain.companyprofile.projection

/** certification current와 한 full report 후보를 비교한 순수 reconciliation 결과다. */
data class CompanyProfileCertificationReconciliationPlan(
    val initialValues: List<CompanyProfileCertificationCandidate>,
    val provenanceMatches: List<CompanyProfileCertificationProvenanceMatch>,
    val changes: List<CompanyProfileCertificationChange>,
)

/** certification 값이 같아 provenance만 추가할 current·candidate 쌍이다. */
data class CompanyProfileCertificationProvenanceMatch(
    val current: CompanyProfileCertificationCurrent,
    val candidate: CompanyProfileCertificationCandidate,
)

/** certification type 한 건의 typed ADD·UPDATE·REMOVE 후보다. */
data class CompanyProfileCertificationChange(
    val action: CompanyProfileChangeAction,
    val current: CompanyProfileCertificationCurrent?,
    val candidate: CompanyProfileCertificationCandidate?,
    val expectedTargetVersion: Long,
) {
    init {
        require(
            (action == CompanyProfileChangeAction.ADD && current == null && candidate != null) ||
                (action == CompanyProfileChangeAction.UPDATE && current != null && candidate != null) ||
                (action == CompanyProfileChangeAction.REMOVE && current != null && candidate == null),
        ) { "Certification change action and values do not match" }
        require(expectedTargetVersion >= 0L) { "Certification expected target version must not be negative" }
    }
}

/** report는 빈 certification family만 초기 반영하고 이후 차이는 proposal 후보로 만든다. */
object CompanyProfileCertificationReconciliationPolicy {
    /** YES·NO·UNKNOWN typed 상태를 certification type별로 비교한다. */
    fun reconcile(
        currentValues: List<CompanyProfileCertificationCurrent>,
        candidates: List<CompanyProfileCertificationCandidate>,
    ): CompanyProfileCertificationReconciliationPlan {
        require(currentValues.distinctBy { it.type }.size == currentValues.size) { "Duplicate current certification type" }
        require(candidates.distinctBy { it.type }.size == candidates.size) { "Duplicate candidate certification type" }
        if (currentValues.isEmpty()) {
            return CompanyProfileCertificationReconciliationPlan(candidates, emptyList(), emptyList())
        }

        val aggregateByType = currentValues.associateBy { it.type }
        val currentByType = currentValues.filter(CompanyProfileCertificationCurrent::isActive).associateBy { it.type }
        val candidateByType = candidates.associateBy { it.type }
        val provenance = mutableListOf<CompanyProfileCertificationProvenanceMatch>()
        val changes = mutableListOf<CompanyProfileCertificationChange>()
        (currentByType.keys + candidateByType.keys).sortedBy { it.name }.forEach { type ->
            val current = currentByType[type]
            val candidate = candidateByType[type]
            when {
                current == null ->
                    changes +=
                        CompanyProfileCertificationChange(
                            CompanyProfileChangeAction.ADD,
                            null,
                            candidate,
                            aggregateByType[type]?.version ?: 0L,
                        )

                candidate == null ->
                    changes +=
                        CompanyProfileCertificationChange(
                            CompanyProfileChangeAction.REMOVE,
                            current,
                            null,
                            current.version,
                        )
                current.status == candidate.status ->
                    provenance += CompanyProfileCertificationProvenanceMatch(current, candidate)

                else ->
                    changes +=
                        CompanyProfileCertificationChange(
                            CompanyProfileChangeAction.UPDATE,
                            current,
                            candidate,
                            current.version,
                        )
            }
        }
        return CompanyProfileCertificationReconciliationPlan(emptyList(), provenance, changes)
    }
}
