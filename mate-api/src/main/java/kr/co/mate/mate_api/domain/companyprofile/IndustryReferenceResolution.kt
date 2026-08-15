package kr.co.mate.mate_api.domain.companyprofile

/** 업종 resolver가 적용한 가장 높은 우선순위의 일치 방식이다. */
enum class IndustryReferenceMatchMethod {
    CURRENT_CODE,
    CURRENT_NAME,
    OFFICIAL_ALIAS,
    OFFICIAL_SUCCESSOR,
}

/** source 원문을 변경하지 않고 업종 해석에 필요한 입력만 전달한다. */
data class IndustryReferenceResolutionRequest(
    val sourceSystem: IndustryReferenceSourceSystem,
    val legalRegime: IndustryLegalRegime?,
    val rawCode: String?,
    val rawName: String?,
) {
    init {
        require(rawCode == null || rawCode.length <= MAX_CODE_LENGTH) { "Industry source code is too long" }
        require(rawName == null || rawName.length <= MAX_NAME_LENGTH) { "Industry source name is too long" }
    }

    private companion object {
        const val MAX_CODE_LENGTH = 20
        const val MAX_NAME_LENGTH = 200
    }
}

/** 우선순위가 적용된 업종 해석 결과이며 확정·모호·미매핑을 명시적으로 구분한다. */
sealed interface IndustryReferenceResolution {
    val normalizedSourceName: String?

    /** 한 개의 현재 업종으로 결정된 결과다. */
    data class Resolved(
        val target: IndustryReferenceTarget,
        val matchMethod: IndustryReferenceMatchMethod,
        val mappingId: Long?,
        val displaySubcategoryName: String?,
        override val normalizedSourceName: String?,
    ) : IndustryReferenceResolution

    /** 같은 우선순위에서 서로 다른 현재 업종 후보가 남은 결과다. */
    data class Ambiguous(
        val candidates: List<IndustryReferenceTarget>,
        override val normalizedSourceName: String?,
    ) : IndustryReferenceResolution {
        init {
            require(candidates.map { it.id }.distinct().size > 1) {
                "Ambiguous industry resolution requires different targets"
            }
        }
    }

    /** 같은 current target이어도 서로 다른 legacy 세부 공종 의미가 남아 자동 확정할 수 없는 결과다. */
    data class AmbiguousMeaning(
        val candidates: List<IndustryReferenceMeaningCandidate>,
        override val normalizedSourceName: String?,
    ) : IndustryReferenceResolution {
        init {
            require(candidates.map(IndustryReferenceMeaningCandidate::semanticKey).distinct().size > 1) {
                "Ambiguous industry meaning requires different semantic candidates"
            }
        }
    }

    /** 허용된 exact·alias·공식 승계 규칙으로 해석되지 않은 결과다. */
    data class Unmapped(
        override val normalizedSourceName: String?,
    ) : IndustryReferenceResolution
}

/** unknown-regime 공식 승계 후보의 current target과 legacy 표시 의미를 함께 표현한다. */
data class IndustryReferenceMeaningCandidate(
    val target: IndustryReferenceTarget,
    val displaySubcategoryName: String,
) {
    init {
        require(displaySubcategoryName.isNotBlank()) { "Industry reference display subcategory must not be blank" }
    }

    internal fun semanticKey(): Pair<Long, String> = target.id to displaySubcategoryName
}
