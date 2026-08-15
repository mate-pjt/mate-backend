package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.IndustryLegalRegime
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMappingKind
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceSourceSystem
import java.time.LocalDate

/** 업종 resolver가 active current industry와 공식 reference mapping을 조회하는 output port다. */
interface IndustryReferenceMappingPort {
    /** G2B current code가 정확히 같은 active 업종을 조회한다. */
    fun findCurrentByExactCode(code: String): IndustryReferenceTargetReadModel?

    /** 제한된 정규화 규칙을 적용한 current name 후보를 모호성 판단에 필요한 범위로 조회한다. */
    fun findCurrentByNormalizedName(normalizedName: String): List<IndustryReferenceTargetReadModel>

    /** source scope·code match mode·mapping kind가 같은 후보를 모호성 판단에 필요한 범위로 조회한다. */
    fun findMappings(query: IndustryReferenceMappingQuery): List<IndustryReferenceMappingReadModel>

    /** 법적 제도 미확정 G2B 원문에 허용된 generic 공식 승계 의미를 최대 두 개 조회한다. */
    fun findUnknownRegimeOfficialSuccessors(query: UnknownRegimeOfficialSuccessorQuery): List<IndustryReferenceMappingReadModel>

    /** 공고 source의 exact legacy code와 normalized name이 모두 같은 공식 승계 의미를 최대 두 개 조회한다. */
    fun findUnknownRegimeOfficialSuccessorsByExactCode(
        query: UnknownRegimeOfficialSuccessorByCodeQuery,
    ): List<IndustryReferenceMappingReadModel>
}

/** 공고의 법적 제도를 추정하지 않고 source code와 이름이 모두 exact인 successor를 조회한다. */
data class UnknownRegimeOfficialSuccessorByCodeQuery(
    val sourceSystem: IndustryReferenceSourceSystem,
    val sourceCode: String,
    val normalizedSourceName: String,
) {
    init {
        require(sourceSystem in setOf(IndustryReferenceSourceSystem.G2B_NOTICE, IndustryReferenceSourceSystem.COMMON)) {
            "Unknown-regime exact-code successor scope must be G2B_NOTICE or COMMON"
        }
        require(sourceCode.isNotBlank()) { "Unknown-regime successor source code must not be blank" }
        require(normalizedSourceName.isNotBlank()) { "Unknown-regime successor source name must not be blank" }
    }
}

/** legal regime을 추정하지 않고 한 G2B source scope의 exact legacy name successor만 조회하는 조건이다. */
data class UnknownRegimeOfficialSuccessorQuery(
    val sourceSystem: IndustryReferenceSourceSystem,
    val normalizedSourceName: String,
) {
    init {
        require(
            sourceSystem in
                setOf(
                    IndustryReferenceSourceSystem.G2B_REPORT,
                    IndustryReferenceSourceSystem.G2B_NOTICE,
                    IndustryReferenceSourceSystem.COMMON,
                ),
        ) {
            "Unknown-regime successor scope must be a supported G2B source or COMMON"
        }
        require(normalizedSourceName.isNotBlank()) { "Unknown-regime successor source name must not be blank" }
    }
}

/** source code가 정확히 일치하는 규칙과 code가 없는 일반 이름 규칙을 구분한다. */
enum class IndustryReferenceSourceCodeMatchMode {
    EXACT,
    GENERIC,
}

/** alias 또는 공식 승계 후보를 한 source scope에서 조회하는 조건이다. */
data class IndustryReferenceMappingQuery(
    val sourceSystem: IndustryReferenceSourceSystem,
    val legalRegime: IndustryLegalRegime,
    val sourceCode: String?,
    val sourceCodeMatchMode: IndustryReferenceSourceCodeMatchMode,
    val normalizedSourceName: String,
    val kind: IndustryReferenceMappingKind,
) {
    init {
        when (sourceCodeMatchMode) {
            IndustryReferenceSourceCodeMatchMode.EXACT ->
                require(!sourceCode.isNullOrBlank()) { "Exact industry mapping query requires a source code" }

            IndustryReferenceSourceCodeMatchMode.GENERIC ->
                require(sourceCode == null) { "Generic industry mapping query must not have a source code" }
        }
        require(normalizedSourceName.isNotBlank()) { "Industry mapping query source name must not be blank" }
    }
}

/** persistence에서 조회한 active current industry를 resolver에 반환하는 read model이다. */
data class IndustryReferenceTargetReadModel(
    val id: Long,
    val code: String,
    val name: String,
)

/** persistence에서 조회한 active deterministic mapping과 근거를 resolver에 반환하는 read model이다. */
data class IndustryReferenceMappingReadModel(
    val id: Long,
    val legalRegime: IndustryLegalRegime,
    val sourceSystem: IndustryReferenceSourceSystem,
    val sourceCode: String?,
    val normalizedSourceName: String,
    val kind: IndustryReferenceMappingKind,
    val target: IndustryReferenceTargetReadModel,
    val displaySubcategoryName: String?,
    val authorityName: String,
    val authorityUrl: String,
    val effectiveFrom: LocalDate,
    val mappingVersion: String,
)
