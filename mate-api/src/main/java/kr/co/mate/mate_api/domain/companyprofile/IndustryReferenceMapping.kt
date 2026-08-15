package kr.co.mate.mate_api.domain.companyprofile

import java.time.LocalDate

/** 업종 전환 근거를 구분하는 법적 제도 영역이다. */
enum class IndustryLegalRegime {
    CONSTRUCTION,
    ELECTRICAL,
    INFORMATION_COMMUNICATION,
    FIRE_FACILITY,
}

/** 업종명이 관측된 외부 source 또는 여러 source가 공유하는 기준표다. */
enum class IndustryReferenceSourceSystem {
    G2B_REPORT,
    G2B_NOTICE,
    NARA_COMPANY,
    COMMON,
}

/** 현재 업종의 공식 별칭과 구업종의 공식 승계 관계를 구분한다. */
enum class IndustryReferenceMappingKind {
    NAME_ALIAS,
    OFFICIAL_SUCCESSOR,
}

/** resolver가 반환하는 현재 active 업종 식별 정보다. */
data class IndustryReferenceTarget(
    val id: Long,
    val code: String,
    val name: String,
) {
    init {
        require(id > 0L) { "Industry reference target ID must be positive" }
        require(code.isNotBlank()) { "Industry reference target code must not be blank" }
        require(name.isNotBlank()) { "Industry reference target name must not be blank" }
    }
}

/** 공식 근거와 현재 업종 target을 함께 보존하는 읽기 전용 업종 매핑이다. */
data class IndustryReferenceMapping(
    val id: Long,
    val legalRegime: IndustryLegalRegime,
    val sourceSystem: IndustryReferenceSourceSystem,
    val sourceCode: String?,
    val normalizedSourceName: String,
    val kind: IndustryReferenceMappingKind,
    val target: IndustryReferenceTarget,
    val displaySubcategoryName: String?,
    val authorityName: String,
    val authorityUrl: String,
    val effectiveFrom: LocalDate,
    val mappingVersion: String,
) {
    init {
        require(id > 0L) { "Industry reference mapping ID must be positive" }
        require(sourceCode == null || sourceCode.isNotBlank()) { "Industry reference source code must not be blank" }
        require(normalizedSourceName.isNotBlank()) { "Normalized industry source name must not be blank" }
        require(authorityName.isNotBlank()) { "Industry reference authority name must not be blank" }
        require(authorityUrl.isNotBlank()) { "Industry reference authority URL must not be blank" }
        require(mappingVersion.isNotBlank()) { "Industry reference mapping version must not be blank" }
        require(
            (kind == IndustryReferenceMappingKind.NAME_ALIAS && displaySubcategoryName == null) ||
                (kind == IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR && !displaySubcategoryName.isNullOrBlank()),
        ) { "Industry reference mapping kind and display subcategory do not match" }
    }
}
