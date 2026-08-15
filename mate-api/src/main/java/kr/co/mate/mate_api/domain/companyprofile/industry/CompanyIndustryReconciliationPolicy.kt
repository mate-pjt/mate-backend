package kr.co.mate.mate_api.domain.companyprofile.industry

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction

/** 완전 매핑 여부를 보존하며 업종 ADD·REMOVE·대표 변경을 만드는 순수 정책이다. */
object CompanyIndustryReconciliationPolicy {
    /** unresolved row가 하나라도 있으면 모든 membership REMOVE를 억제한다. */
    fun plan(
        currentMemberships: List<CompanyIndustryMembershipCurrent>,
        currentRepresentative: CompanyIndustryRepresentativeCurrent,
        observations: List<CompanyIndustryObservation>,
    ): CompanyIndustryReconciliationPlan {
        require(observations.isNotEmpty()) { "Industry reconciliation requires source observations" }
        val resolved = observations.filter { it.candidate.resolutionStatus == CompanyIndustryResolutionStatus.RESOLVED }
        val resolvedByIndustry =
            resolved
                .groupBy { requireNotNull(it.candidate.matchedIndustryId) }
                .mapValues { (_, values) -> values.minBy { it.candidate.registrationOrder } }
        val currentByIndustry = currentMemberships.associateBy(CompanyIndustryMembershipCurrent::industryId)
        val complete = observations.all { it.candidate.resolutionStatus == CompanyIndustryResolutionStatus.RESOLVED }

        val membershipChanges = mutableListOf<CompanyIndustryMembershipChange>()
        resolvedByIndustry.forEach { (industryId, observation) ->
            if (industryId !in currentByIndustry) {
                membershipChanges +=
                    CompanyIndustryMembershipChange(
                        action = CompanyProfileChangeAction.ADD,
                        industryId = industryId,
                        expectedVersion = 0L,
                        sourceObservation = observation,
                    )
            }
        }
        if (complete) {
            currentMemberships
                .filter { it.industryId !in resolvedByIndustry }
                .forEach { current ->
                    membershipChanges +=
                        CompanyIndustryMembershipChange(
                            action = CompanyProfileChangeAction.REMOVE,
                            industryId = current.industryId,
                            expectedVersion = current.version,
                            sourceObservation = null,
                        )
                }
        }

        val representative = CompanyIndustryRepresentativePolicy.derive(observations)
        val representativeChange =
            representative
                .takeIf { it.status != CompanyIndustryRepresentativeStatus.UNDETERMINED }
                ?.takeIf {
                    it.status != currentRepresentative.status ||
                        it.selectedIndustryId != currentRepresentative.selectedIndustryId
                }?.let {
                    CompanyIndustryRepresentativeChange(
                        before = currentRepresentative,
                        after = it,
                        expectedVersion = currentRepresentative.version,
                    )
                }

        val membershipProvenances =
            resolved.mapNotNull { observation ->
                currentByIndustry[observation.candidate.matchedIndustryId]
                    ?.let { membership -> CompanyIndustryMembershipProvenanceMatch(membership, observation) }
            }
        val representativeProvenance =
            representative.takeIf {
                it.status != CompanyIndustryRepresentativeStatus.UNDETERMINED &&
                    it.status == currentRepresentative.status &&
                    it.selectedIndustryId == currentRepresentative.selectedIndustryId
            }

        return CompanyIndustryReconciliationPlan(
            completeMapping = complete,
            membershipChanges = membershipChanges.sortedBy(CompanyIndustryMembershipChange::industryId),
            membershipProvenances = membershipProvenances,
            representativeChange = representativeChange,
            representativeProvenance = representativeProvenance,
        )
    }
}

/** source representative flags만으로 fallback 없이 대표 상태를 결정한다. */
object CompanyIndustryRepresentativePolicy {
    /** raw code exact duplicate를 한 등록업종으로 보며 fallback 없이 대표 상태를 파생한다. */
    fun derive(observations: List<CompanyIndustryObservation>): CompanyIndustryRepresentativeCandidate {
        val representativeRows =
            observations
                .distinctBy { it.candidate.rawCode }
                .filter { it.candidate.representative }
        if (representativeRows.isEmpty()) {
            return CompanyIndustryRepresentativeCandidate(CompanyIndustryRepresentativeStatus.NONE, null, null)
        }
        if (representativeRows.size != 1) {
            return CompanyIndustryRepresentativeCandidate(CompanyIndustryRepresentativeStatus.UNDETERMINED, null, null)
        }
        val selected = representativeRows.single()
        val industryId = selected.candidate.matchedIndustryId
        return if (selected.candidate.resolutionStatus == CompanyIndustryResolutionStatus.RESOLVED && industryId != null) {
            CompanyIndustryRepresentativeCandidate(CompanyIndustryRepresentativeStatus.SELECTED, industryId, selected)
        } else {
            CompanyIndustryRepresentativeCandidate(CompanyIndustryRepresentativeStatus.UNDETERMINED, null, null)
        }
    }
}

/** 현재 membership과 source 관측 사이에서 발견한 ADD 또는 REMOVE다. */
data class CompanyIndustryMembershipChange(
    val action: CompanyProfileChangeAction,
    val industryId: Long,
    val expectedVersion: Long,
    val sourceObservation: CompanyIndustryObservation?,
) {
    init {
        require(action in setOf(CompanyProfileChangeAction.ADD, CompanyProfileChangeAction.REMOVE)) {
            "Industry membership proposal must be ADD or REMOVE"
        }
        require((action == CompanyProfileChangeAction.ADD) == (sourceObservation != null)) {
            "Industry membership source observation shape is invalid"
        }
    }
}

/** source 대표 flag가 확정한 대표 상태와 선택적 근거 관측이다. */
data class CompanyIndustryRepresentativeCandidate(
    val status: CompanyIndustryRepresentativeStatus,
    val selectedIndustryId: Long?,
    val sourceObservation: CompanyIndustryObservation?,
) {
    init {
        require(
            (
                status == CompanyIndustryRepresentativeStatus.SELECTED &&
                    selectedIndustryId != null &&
                    sourceObservation != null
            ) ||
                (
                    status != CompanyIndustryRepresentativeStatus.SELECTED &&
                        selectedIndustryId == null &&
                        sourceObservation == null
                ),
        ) { "Representative candidate shape is invalid" }
    }
}

/** 현재 대표 상태와 확정 가능한 source 대표 상태 사이의 변경이다. */
data class CompanyIndustryRepresentativeChange(
    val before: CompanyIndustryRepresentativeCurrent,
    val after: CompanyIndustryRepresentativeCandidate,
    val expectedVersion: Long,
)

/** 기존 membership과 같은 값으로 확인된 source 관측의 연결이다. */
data class CompanyIndustryMembershipProvenanceMatch(
    val membership: CompanyIndustryMembershipCurrent,
    val observation: CompanyIndustryObservation,
)

/** 업종 membership·대표 변경과 same-value provenance를 분리한 reconciliation 결과다. */
data class CompanyIndustryReconciliationPlan(
    val completeMapping: Boolean,
    val membershipChanges: List<CompanyIndustryMembershipChange>,
    val membershipProvenances: List<CompanyIndustryMembershipProvenanceMatch>,
    val representativeChange: CompanyIndustryRepresentativeChange?,
    val representativeProvenance: CompanyIndustryRepresentativeCandidate?,
)
