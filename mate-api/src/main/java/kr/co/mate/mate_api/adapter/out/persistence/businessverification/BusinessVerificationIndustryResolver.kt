package kr.co.mate.mate_api.adapter.out.persistence.businessverification

import kr.co.mate.mate_api.domain.businessverification.NaraIndustryCandidate
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import org.jooq.DSLContext

/** 나라장터 업종을 내부 업종 master와 연결하고 주력 업종을 결정한다. */
internal class BusinessVerificationIndustryResolver {
    fun resolve(
        tx: DSLContext,
        candidates: List<NaraIndustryCandidate>,
    ): BusinessVerificationIndustryResolution {
        if (candidates.isEmpty()) return BusinessVerificationIndustryResolution(emptyList(), null)
        val masterByCode =
            tx
                .select(INDUSTRIES.ID, INDUSTRIES.CODE, INDUSTRIES.NAME, INDUSTRIES.IS_ACTIVE)
                .from(INDUSTRIES)
                .where(INDUSTRIES.CODE.`in`(candidates.map { it.industryCode }.distinct()))
                .and(INDUSTRIES.DELETED_AT.isNull)
                .fetch()
                .associateBy { requiredPersistenceValue(it[INDUSTRIES.CODE], "업종 마스터 code가 없습니다.") }
        val mappings =
            candidates.sortedBy { it.registrationOrder }.map { candidate ->
                val master = masterByCode[candidate.industryCode]
                when {
                    master == null -> BusinessVerificationIndustryMapping(candidate, null, null, MAPPING_UNMATCHED)
                    master[INDUSTRIES.IS_ACTIVE] != true ->
                        BusinessVerificationIndustryMapping(candidate, null, null, MAPPING_INACTIVE)
                    else ->
                        BusinessVerificationIndustryMapping(
                            candidate,
                            requiredPersistenceValue(master[INDUSTRIES.ID], "업종 마스터 ID가 없습니다."),
                            requiredPersistenceValue(master[INDUSTRIES.NAME], "업종 마스터 이름이 없습니다."),
                            MAPPING_MATCHED,
                        )
                }
            }
        val primary =
            mappings
                .asSequence()
                .filter { it.industryId != null }
                .sortedWith(
                    compareByDescending<BusinessVerificationIndustryMapping> { it.candidate.representative }
                        .thenBy { it.candidate.registrationOrder },
                ).firstOrNull()
        return BusinessVerificationIndustryResolution(mappings, primary)
    }
}

internal data class BusinessVerificationIndustryResolution(
    val mappings: List<BusinessVerificationIndustryMapping>,
    val primary: BusinessVerificationIndustryMapping?,
)

internal data class BusinessVerificationIndustryMapping(
    val candidate: NaraIndustryCandidate,
    val industryId: Long?,
    val resolvedName: String?,
    val status: String,
)
