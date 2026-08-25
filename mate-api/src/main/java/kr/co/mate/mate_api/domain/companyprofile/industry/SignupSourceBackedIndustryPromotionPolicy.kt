package kr.co.mate.mate_api.domain.companyprofile.industry

/** 가입 수집에서 실제로 확인된 활성 업종만 회사 업종으로 옮길 계획을 만든다. */
object SignupSourceBackedIndustryPromotionPolicy {
    /** 나라장터가 대표 업종을 한 건으로 명확히 표시한 경우에만 그 업종을 주력으로 정한다. */
    fun plan(
        observations: List<CompanyIndustryObservation>,
        activeIndustryIds: Set<Long>,
    ): SignupSourceBackedIndustryPromotionPlan {
        val sourceByIndustry =
            observations
                .filter { observation ->
                    observation.candidate.resolutionStatus == CompanyIndustryResolutionStatus.RESOLVED &&
                        observation.candidate.matchedIndustryId in activeIndustryIds
                }.groupBy { requireNotNull(it.candidate.matchedIndustryId) }
                .mapValues { (_, sources) -> sources.minBy { it.candidate.registrationOrder } }
        val representative = CompanyIndustryRepresentativePolicy.derive(observations)
        val primaryIndustryId =
            representative.selectedIndustryId?.takeIf { it in sourceByIndustry }
        return SignupSourceBackedIndustryPromotionPlan(
            memberships =
                sourceByIndustry
                    .map { (industryId, source) ->
                        SignupSourceBackedIndustryMembership(
                            industryId = industryId,
                            primary = industryId == primaryIndustryId,
                            source = source,
                        )
                    }.sortedWith(
                        compareBy<SignupSourceBackedIndustryMembership> { it.source.candidate.registrationOrder }
                            .thenBy { it.industryId },
                    ),
            representative =
                if (
                    representative.status == CompanyIndustryRepresentativeStatus.SELECTED &&
                    primaryIndustryId == null
                ) {
                    CompanyIndustryRepresentativeCandidate(
                        CompanyIndustryRepresentativeStatus.UNDETERMINED,
                        null,
                        null,
                    )
                } else {
                    representative
                },
        )
    }
}

data class SignupSourceBackedIndustryPromotionPlan(
    val memberships: List<SignupSourceBackedIndustryMembership>,
    val representative: CompanyIndustryRepresentativeCandidate,
)

data class SignupSourceBackedIndustryMembership(
    val industryId: Long,
    val primary: Boolean,
    val source: CompanyIndustryObservation,
)
