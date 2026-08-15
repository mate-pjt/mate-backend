package kr.co.mate.mate_api.application.service.companyprofile

import kr.co.mate.mate_api.application.port.input.companyprofile.IndustryReferenceResolver
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingPort
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceSourceCodeMatchMode
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceTargetReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.UnknownRegimeOfficialSuccessorQuery
import kr.co.mate.mate_api.domain.companyprofile.IndustryLegalRegime
import kr.co.mate.mate_api.domain.companyprofile.IndustryNameNormalizer
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMapping
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMappingKind
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMeaningCandidate
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolution
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolutionRequest
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceSourceSystem
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** exact current 값, 공식 alias, 공식 successor 순서로 업종 reference를 결정하는 application service다. */
@Service
@Transactional(readOnly = true)
class IndustryReferenceResolutionService(
    private val mappingPort: IndustryReferenceMappingPort,
) : IndustryReferenceResolver {
    /** 동일 단계 target을 합치고 다른 target은 모호함으로 남겨 업종 입력 한 건을 해석한다. */
    override fun resolve(request: IndustryReferenceResolutionRequest): IndustryReferenceResolution {
        val sourceCode = request.rawCode?.trim()?.takeIf(String::isNotEmpty)
        if (sourceCode != null) {
            mappingPort.findCurrentByExactCode(sourceCode)?.let { target ->
                return resolvedCurrentTarget(
                    target = target.toDomain(),
                    method = IndustryReferenceMatchMethod.CURRENT_CODE,
                    normalizedSourceName = null,
                )
            }
        }

        val normalizedSourceName =
            request.rawName
                ?.let(IndustryNameNormalizer::normalize)
                ?.takeIf(String::isNotEmpty)
                ?: return IndustryReferenceResolution.Unmapped(normalizedSourceName = null)

        resolveTargets(
            targets =
                mappingPort
                    .findCurrentByNormalizedName(normalizedSourceName)
                    .map { it.toDomain() },
            method = IndustryReferenceMatchMethod.CURRENT_NAME,
            normalizedSourceName = normalizedSourceName,
        )?.let { return it }

        val legalRegime = request.legalRegime
        if (legalRegime == null) {
            resolveUnknownRegimeReportSuccessor(
                sourceSystem = request.sourceSystem,
                sourceCode = sourceCode,
                normalizedSourceName = normalizedSourceName,
            )?.let { return it }
            return IndustryReferenceResolution.Unmapped(normalizedSourceName)
        }

        resolveMappingsBySourcePrecedence(
            sourceSystem = request.sourceSystem,
            legalRegime = legalRegime,
            sourceCode = sourceCode,
            normalizedSourceName = normalizedSourceName,
            kind = IndustryReferenceMappingKind.NAME_ALIAS,
            method = IndustryReferenceMatchMethod.OFFICIAL_ALIAS,
        )?.let { return it }

        resolveMappingsBySourcePrecedence(
            sourceSystem = request.sourceSystem,
            legalRegime = legalRegime,
            sourceCode = sourceCode,
            normalizedSourceName = normalizedSourceName,
            kind = IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
            method = IndustryReferenceMatchMethod.OFFICIAL_SUCCESSOR,
        )?.let { return it }

        return IndustryReferenceResolution.Unmapped(normalizedSourceName)
    }

    /** G2B report의 code 없는 exact legacy name에만 legal-regime 전체 successor fallback을 적용한다. */
    private fun resolveUnknownRegimeReportSuccessor(
        sourceSystem: IndustryReferenceSourceSystem,
        sourceCode: String?,
        normalizedSourceName: String,
    ): IndustryReferenceResolution? {
        if (sourceSystem != IndustryReferenceSourceSystem.G2B_REPORT || sourceCode != null) {
            return null
        }
        listOf(IndustryReferenceSourceSystem.G2B_REPORT, IndustryReferenceSourceSystem.COMMON).forEach { scope ->
            val mappings =
                mappingPort
                    .findUnknownRegimeOfficialSuccessors(
                        UnknownRegimeOfficialSuccessorQuery(scope, normalizedSourceName),
                    ).map { it.toDomain() }
            resolveUnknownRegimeMeanings(mappings, normalizedSourceName)?.let { return it }
        }
        return null
    }

    /** 서로 다른 target 또는 legacy 표시 의미가 두 개면 자동 확정하지 않는다. */
    private fun resolveUnknownRegimeMeanings(
        mappings: List<IndustryReferenceMapping>,
        normalizedSourceName: String,
    ): IndustryReferenceResolution? {
        if (mappings.isEmpty()) {
            return null
        }
        val mappingsByMeaning = mappings.groupBy { it.target.id to it.displaySubcategoryName }
        if (mappingsByMeaning.size == 1) {
            val mapping = mappingsByMeaning.values.single().minBy(IndustryReferenceMapping::id)
            return IndustryReferenceResolution.Resolved(
                target = mapping.target,
                matchMethod = IndustryReferenceMatchMethod.OFFICIAL_SUCCESSOR,
                mappingId = mapping.id,
                displaySubcategoryName = mapping.displaySubcategoryName,
                normalizedSourceName = normalizedSourceName,
            )
        }
        val distinctTargets = mappingsByMeaning.values.map { it.first().target }.distinctBy(IndustryReferenceTarget::id)
        if (distinctTargets.size > 1) {
            return IndustryReferenceResolution.Ambiguous(
                candidates = distinctTargets.sortedBy(IndustryReferenceTarget::code),
                normalizedSourceName = normalizedSourceName,
            )
        }
        return IndustryReferenceResolution.AmbiguousMeaning(
            candidates =
                mappingsByMeaning.values
                    .map { it.first() }
                    .map { mapping ->
                        IndustryReferenceMeaningCandidate(
                            target = mapping.target,
                            displaySubcategoryName = requireNotNull(mapping.displaySubcategoryName),
                        )
                    }.sortedBy(IndustryReferenceMeaningCandidate::displaySubcategoryName),
            normalizedSourceName = normalizedSourceName,
        )
    }

    /** source scope마다 code-specific을 generic보다 먼저 적용하고 이후 COMMON scope로 fallback한다. */
    private fun resolveMappingsBySourcePrecedence(
        sourceSystem: IndustryReferenceSourceSystem,
        legalRegime: IndustryLegalRegime,
        sourceCode: String?,
        normalizedSourceName: String,
        kind: IndustryReferenceMappingKind,
        method: IndustryReferenceMatchMethod,
    ): IndustryReferenceResolution? {
        val sourceScopes =
            if (sourceSystem == IndustryReferenceSourceSystem.COMMON) {
                listOf(IndustryReferenceSourceSystem.COMMON)
            } else {
                listOf(sourceSystem, IndustryReferenceSourceSystem.COMMON)
            }

        sourceScopes.forEach { sourceScope ->
            if (sourceCode != null) {
                resolveMappings(
                    mappings =
                        findMappings(
                            sourceSystem = sourceScope,
                            legalRegime = legalRegime,
                            sourceCode = sourceCode,
                            sourceCodeMatchMode = IndustryReferenceSourceCodeMatchMode.EXACT,
                            normalizedSourceName = normalizedSourceName,
                            kind = kind,
                        ),
                    method = method,
                    normalizedSourceName = normalizedSourceName,
                )?.let { return it }
            }

            resolveMappings(
                mappings =
                    findMappings(
                        sourceSystem = sourceScope,
                        legalRegime = legalRegime,
                        sourceCode = null,
                        sourceCodeMatchMode = IndustryReferenceSourceCodeMatchMode.GENERIC,
                        normalizedSourceName = normalizedSourceName,
                        kind = kind,
                    ),
                method = method,
                normalizedSourceName = normalizedSourceName,
            )?.let { return it }
        }
        return null
    }

    /** 한 source scope의 persistence read model을 도메인 mapping으로 변환한다. */
    private fun findMappings(
        sourceSystem: IndustryReferenceSourceSystem,
        legalRegime: IndustryLegalRegime,
        sourceCode: String?,
        sourceCodeMatchMode: IndustryReferenceSourceCodeMatchMode,
        normalizedSourceName: String,
        kind: IndustryReferenceMappingKind,
    ): List<IndustryReferenceMapping> =
        mappingPort
            .findMappings(
                IndustryReferenceMappingQuery(
                    sourceSystem = sourceSystem,
                    legalRegime = legalRegime,
                    sourceCode = sourceCode,
                    sourceCodeMatchMode = sourceCodeMatchMode,
                    normalizedSourceName = normalizedSourceName,
                    kind = kind,
                ),
            ).map { it.toDomain() }

    /** unique current code 조회 결과를 확정된 current target으로 만든다. */
    private fun resolvedCurrentTarget(
        target: IndustryReferenceTarget,
        method: IndustryReferenceMatchMethod,
        normalizedSourceName: String?,
    ): IndustryReferenceResolution.Resolved =
        IndustryReferenceResolution.Resolved(
            target = target,
            matchMethod = method,
            mappingId = null,
            displaySubcategoryName = null,
            normalizedSourceName = normalizedSourceName,
        )

    /** 같은 target mapping은 합치고 서로 다른 target은 ambiguous 결과로 만든다. */
    private fun resolveMappings(
        mappings: List<IndustryReferenceMapping>,
        method: IndustryReferenceMatchMethod,
        normalizedSourceName: String,
    ): IndustryReferenceResolution? {
        if (mappings.isEmpty()) {
            return null
        }
        val mappingsByTarget = mappings.groupBy { it.target.id }
        if (mappingsByTarget.size > 1) {
            return IndustryReferenceResolution.Ambiguous(
                candidates = mappingsByTarget.values.map { it.first().target }.sortedBy(IndustryReferenceTarget::code),
                normalizedSourceName = normalizedSourceName,
            )
        }
        val mapping = mappingsByTarget.values.single().minBy(IndustryReferenceMapping::id)
        return IndustryReferenceResolution.Resolved(
            target = mapping.target,
            matchMethod = method,
            mappingId = mapping.id,
            displaySubcategoryName = mapping.displaySubcategoryName,
            normalizedSourceName = normalizedSourceName,
        )
    }

    /** current lookup 후보를 target ID로 합쳐 resolved 또는 ambiguous 결과로 만든다. */
    private fun resolveTargets(
        targets: List<IndustryReferenceTarget>,
        method: IndustryReferenceMatchMethod,
        normalizedSourceName: String?,
    ): IndustryReferenceResolution? {
        val distinctTargets = targets.distinctBy(IndustryReferenceTarget::id)
        return when (distinctTargets.size) {
            0 -> null
            1 ->
                IndustryReferenceResolution.Resolved(
                    target = distinctTargets.single(),
                    matchMethod = method,
                    mappingId = null,
                    displaySubcategoryName = null,
                    normalizedSourceName = normalizedSourceName,
                )

            else ->
                IndustryReferenceResolution.Ambiguous(
                    candidates = distinctTargets.sortedBy(IndustryReferenceTarget::code),
                    normalizedSourceName = normalizedSourceName,
                )
        }
    }

    private fun IndustryReferenceTargetReadModel.toDomain(): IndustryReferenceTarget =
        IndustryReferenceTarget(
            id = id,
            code = code,
            name = name,
        )

    private fun IndustryReferenceMappingReadModel.toDomain(): IndustryReferenceMapping =
        IndustryReferenceMapping(
            id = id,
            legalRegime = legalRegime,
            sourceSystem = sourceSystem,
            sourceCode = sourceCode,
            normalizedSourceName = normalizedSourceName,
            kind = kind,
            target = target.toDomain(),
            displaySubcategoryName = displaySubcategoryName,
            authorityName = authorityName,
            authorityUrl = authorityUrl,
            effectiveFrom = effectiveFrom,
            mappingVersion = mappingVersion,
        )
}
