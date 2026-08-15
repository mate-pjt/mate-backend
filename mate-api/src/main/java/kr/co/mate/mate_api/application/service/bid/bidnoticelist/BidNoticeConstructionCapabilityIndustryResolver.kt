package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityIndustryReferenceData
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityIndustryReferencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceTargetReadModel
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimitMappingStatus
import kr.co.mate.mate_api.domain.companyprofile.IndustryNameNormalizer
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceSourceSystem
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 공고 제한에 current exact와 공식 successor만 적용하고 alias·제도 추정을 배제한다. */
@Service
@Transactional(readOnly = true)
class BidNoticeConstructionCapabilityIndustryResolver(
    private val referencePort: BidNoticeConstructionCapabilityIndustryReferencePort,
) {
    /** 단건 호출도 batch 경로와 같은 reference snapshot 의미론으로 해석한다. */
    fun resolve(
        rawCode: String,
        rawName: String,
    ): BidNoticeConstructionCapabilityIndustryResolution =
        resolveAll(listOf(BidNoticeConstructionCapabilityIndustryLookup(rawCode, rawName))).single()

    /** 한 source payload의 lookup 전체를 두 persistence 조회로 읽은 동일 reference snapshot에서 해석한다. */
    fun resolveAll(lookups: List<BidNoticeConstructionCapabilityIndustryLookup>): List<BidNoticeConstructionCapabilityIndustryResolution> {
        if (lookups.isEmpty()) return emptyList()
        val keys = lookups.map(::toKey)
        val resolvableKeys = keys.filter { it.normalizedName.isNotBlank() }.distinct()
        if (resolvableKeys.isEmpty()) return List(keys.size) { unmapped() }

        val index = ReferenceIndex(referencePort.load())
        val resolutions = resolvableKeys.associateWith { resolve(it, index) }
        return keys.map { key -> resolutions[key] ?: unmapped() }
    }

    private fun resolve(
        key: IndustryLookupKey,
        index: ReferenceIndex,
    ): BidNoticeConstructionCapabilityIndustryResolution {
        if (key.sourceCode.isNotEmpty()) {
            index.currentByCode[key.sourceCode]?.let { target ->
                return resolved(target, BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_CODE)
            }
        }
        resolveCurrentName(index.currentByNormalizedName[key.normalizedName].orEmpty())?.let { return it }

        listOf(IndustryReferenceSourceSystem.G2B_NOTICE, IndustryReferenceSourceSystem.COMMON).forEach { scope ->
            if (key.sourceCode.isNotEmpty()) {
                resolveSuccessors(index.successors[SuccessorKey(scope, key.sourceCode, key.normalizedName)].orEmpty())
                    ?.let { return it }
            }
            resolveSuccessors(index.successors[SuccessorKey(scope, null, key.normalizedName)].orEmpty())
                ?.let { return it }
        }
        return unmapped()
    }

    private fun toKey(lookup: BidNoticeConstructionCapabilityIndustryLookup) =
        IndustryLookupKey(
            sourceCode = lookup.rawCode.trim(),
            normalizedName = IndustryNameNormalizer.normalize(lookup.rawName),
        )

    private fun resolveCurrentName(candidates: List<IndustryReferenceTargetReadModel>): BidNoticeConstructionCapabilityIndustryResolution? {
        val targets = candidates.distinctBy(IndustryReferenceTargetReadModel::id)
        return when (targets.size) {
            0 -> null
            1 -> resolved(targets.single(), BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_NAME)
            else -> ambiguous()
        }
    }

    private fun resolveSuccessors(candidates: List<IndustryReferenceMappingReadModel>): BidNoticeConstructionCapabilityIndustryResolution? {
        if (candidates.isEmpty()) return null
        val meanings = candidates.groupBy { it.target.id to it.displaySubcategoryName }
        if (meanings.size != 1) return ambiguous()
        val mapping = meanings.values.single().minBy(IndustryReferenceMappingReadModel::id)
        return resolved(
            target = mapping.target,
            status = BidNoticeConstructionCapabilityLimitMappingStatus.OFFICIAL_SUCCESSOR,
            mappingId = mapping.id,
        )
    }

    private fun resolved(
        target: IndustryReferenceTargetReadModel,
        status: BidNoticeConstructionCapabilityLimitMappingStatus,
        mappingId: Long? = null,
    ) = BidNoticeConstructionCapabilityIndustryResolution(
        mappingStatus = status,
        matchedIndustry = IndustryReferenceTarget(target.id, target.code, target.name),
        industryReferenceMappingId = mappingId,
    )

    private fun ambiguous() =
        BidNoticeConstructionCapabilityIndustryResolution(
            mappingStatus = BidNoticeConstructionCapabilityLimitMappingStatus.AMBIGUOUS,
        )

    private fun unmapped() =
        BidNoticeConstructionCapabilityIndustryResolution(
            mappingStatus = BidNoticeConstructionCapabilityLimitMappingStatus.UNMAPPED,
        )

    private data class IndustryLookupKey(
        val sourceCode: String,
        val normalizedName: String,
    )

    private data class SuccessorKey(
        val sourceSystem: IndustryReferenceSourceSystem,
        val sourceCode: String?,
        val normalizedName: String,
    )

    private class ReferenceIndex(
        data: BidNoticeConstructionCapabilityIndustryReferenceData,
    ) {
        val currentByCode =
            data.currentIndustries
                .groupBy { it.target.code }
                .mapValues { (_, candidates) -> candidates.minBy { it.target.id }.target }
        val currentByNormalizedName =
            data.currentIndustries
                .groupBy({ it.normalizedName }, { it.target })
        val successors =
            data.officialSuccessorMappings.groupBy { mapping ->
                SuccessorKey(mapping.sourceSystem, mapping.sourceCode, mapping.normalizedSourceName)
            }
    }
}

/** batch resolver 입력에서 외부 원문 값만 운반한다. */
data class BidNoticeConstructionCapabilityIndustryLookup(
    val rawCode: String,
    val rawName: String,
)

/** 공고 전용 resolver가 persistence 준비에 넘기는 current 업종과 공식 근거다. */
data class BidNoticeConstructionCapabilityIndustryResolution(
    val mappingStatus: BidNoticeConstructionCapabilityLimitMappingStatus,
    val matchedIndustry: IndustryReferenceTarget? = null,
    val industryReferenceMappingId: Long? = null,
)
