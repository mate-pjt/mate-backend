package kr.co.mate.mate_api.domain.company

/** 회사 주소 앞부분과 일치한 지역 후보 중 하나로 확정할 수 있는 가장 구체적인 지역을 고른다. */
class CompanyAddressRegionSelectionPolicy {
    /** 공백만 정리한 주소를 만들며 빈 주소는 지역을 확정할 수 없는 값으로 처리한다. */
    fun normalizeAddress(baseAddress: String?): String? =
        baseAddress
            ?.trim()
            ?.replace(DUPLICATE_WHITESPACE, " ")
            ?.takeIf(String::isNotEmpty)

    /** 계층 깊이와 일치한 이름 길이가 가장 큰 후보가 한 지역일 때만 해당 지역 ID를 반환한다. */
    fun select(candidates: List<CompanyAddressRegionCandidate>): Long? {
        if (candidates.isEmpty()) return null

        val maximumDepth = candidates.maxOf(CompanyAddressRegionCandidate::depth)
        val deepestCandidates = candidates.filter { candidate -> candidate.depth == maximumDepth }
        val maximumMatchedNameLength = deepestCandidates.maxOf { candidate -> candidate.matchedName.length }
        val mostSpecificRegionIds =
            deepestCandidates
                .asSequence()
                .filter { candidate -> candidate.matchedName.length == maximumMatchedNameLength }
                .map(CompanyAddressRegionCandidate::regionId)
                .distinct()
                .toList()

        return mostSpecificRegionIds.singleOrNull()
    }

    private companion object {
        val DUPLICATE_WHITESPACE = Regex("\\s+")
    }
}

/** 현재 지역 마스터의 이름이 회사 주소 맨 앞과 일치한 후보다. */
data class CompanyAddressRegionCandidate(
    val regionId: Long,
    val depth: Int,
    val matchedName: String,
) {
    init {
        require(regionId > 0L) { "Company address region ID must be positive" }
        require(depth > 0) { "Company address region depth must be positive" }
        require(matchedName.isNotBlank()) { "Company address matched region name must not be blank" }
    }
}
