package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityCurrentIndustry
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityIndustryReferenceData
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityIndustryReferencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingPort
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceSourceCodeMatchMode
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceTargetReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.UnknownRegimeOfficialSuccessorByCodeQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.UnknownRegimeOfficialSuccessorQuery
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMappingKind
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceSourceSystem
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_REFERENCE_MAPPINGS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** active current industry와 deterministic reference row만 읽는 전용 jOOQ persistence adapter다. */
@Repository
class IndustryReferenceMappingPersistenceAdapter(
    private val dsl: DSLContext,
) : IndustryReferenceMappingPort,
    BidNoticeConstructionCapabilityIndustryReferencePort {
    override fun load(): BidNoticeConstructionCapabilityIndustryReferenceData =
        BidNoticeConstructionCapabilityIndustryReferenceData(
            currentIndustries = loadCurrentIndustries(),
            officialSuccessorMappings = loadBidNoticeOfficialSuccessorMappings(),
        )

    override fun findCurrentByExactCode(code: String): IndustryReferenceTargetReadModel? =
        dsl
            .select(INDUSTRIES.ID, INDUSTRIES.CODE, INDUSTRIES.NAME)
            .from(INDUSTRIES)
            .where(activeIndustryCondition())
            .and(INDUSTRIES.CODE.eq(code))
            .orderBy(INDUSTRIES.CODE.asc(), INDUSTRIES.ID.asc())
            .limit(1)
            .fetchOne()
            ?.let(::toTarget)

    override fun findCurrentByNormalizedName(normalizedName: String): List<IndustryReferenceTargetReadModel> =
        dsl
            .select(INDUSTRIES.ID, INDUSTRIES.CODE, INDUSTRIES.NAME)
            .from(INDUSTRIES)
            .where(activeIndustryCondition())
            .and(INDUSTRIES.NORMALIZED_NAME.eq(normalizedName))
            .orderBy(INDUSTRIES.CODE.asc(), INDUSTRIES.ID.asc())
            .limit(AMBIGUITY_READ_LIMIT)
            .fetch(::toTarget)

    override fun findMappings(query: IndustryReferenceMappingQuery): List<IndustryReferenceMappingReadModel> =
        dsl
            .select(
                INDUSTRY_REFERENCE_MAPPINGS.ID,
                INDUSTRY_REFERENCE_MAPPINGS.LEGAL_REGIME,
                INDUSTRY_REFERENCE_MAPPINGS.SOURCE_SYSTEM,
                INDUSTRY_REFERENCE_MAPPINGS.SOURCE_CODE,
                INDUSTRY_REFERENCE_MAPPINGS.NORMALIZED_SOURCE_NAME,
                INDUSTRY_REFERENCE_MAPPINGS.MAPPING_KIND,
                INDUSTRY_REFERENCE_MAPPINGS.DISPLAY_SUBCATEGORY_NAME,
                INDUSTRY_REFERENCE_MAPPINGS.AUTHORITY_NAME,
                INDUSTRY_REFERENCE_MAPPINGS.AUTHORITY_URL,
                INDUSTRY_REFERENCE_MAPPINGS.EFFECTIVE_FROM,
                INDUSTRY_REFERENCE_MAPPINGS.MAPPING_VERSION,
                INDUSTRIES.ID,
                INDUSTRIES.CODE,
                INDUSTRIES.NAME,
            ).from(INDUSTRY_REFERENCE_MAPPINGS)
            .join(INDUSTRIES)
            .on(INDUSTRIES.ID.eq(INDUSTRY_REFERENCE_MAPPINGS.TARGET_INDUSTRY_ID))
            .where(activeIndustryCondition())
            .and(INDUSTRY_REFERENCE_MAPPINGS.IS_ACTIVE.isTrue)
            .and(INDUSTRY_REFERENCE_MAPPINGS.IS_DETERMINISTIC.isTrue)
            .and(INDUSTRY_REFERENCE_MAPPINGS.DELETED_AT.isNull)
            .and(INDUSTRY_REFERENCE_MAPPINGS.SOURCE_SYSTEM.eq(query.sourceSystem.name))
            .and(INDUSTRY_REFERENCE_MAPPINGS.NORMALIZED_SOURCE_NAME.eq(query.normalizedSourceName))
            .and(INDUSTRY_REFERENCE_MAPPINGS.MAPPING_KIND.eq(query.kind.name))
            .and(INDUSTRY_REFERENCE_MAPPINGS.LEGAL_REGIME.eq(query.legalRegime.name))
            .and(sourceCodeCondition(query))
            .orderBy(INDUSTRIES.CODE.asc(), INDUSTRIES.ID.asc(), INDUSTRY_REFERENCE_MAPPINGS.ID.asc())
            .limit(AMBIGUITY_READ_LIMIT)
            .fetch(::toMapping)

    override fun findUnknownRegimeOfficialSuccessors(query: UnknownRegimeOfficialSuccessorQuery): List<IndustryReferenceMappingReadModel> =
        findSemanticSuccessors(unknownRegimeSuccessorCondition(query))

    override fun findUnknownRegimeOfficialSuccessorsByExactCode(
        query: UnknownRegimeOfficialSuccessorByCodeQuery,
    ): List<IndustryReferenceMappingReadModel> =
        findSemanticSuccessors(
            activeOfficialSuccessorCondition(query.sourceSystem.name, query.normalizedSourceName)
                .and(INDUSTRY_REFERENCE_MAPPINGS.SOURCE_CODE.eq(query.sourceCode)),
        )

    private fun loadCurrentIndustries(): List<BidNoticeConstructionCapabilityCurrentIndustry> =
        dsl
            .select(INDUSTRIES.ID, INDUSTRIES.CODE, INDUSTRIES.NAME, INDUSTRIES.NORMALIZED_NAME)
            .from(INDUSTRIES)
            .where(activeIndustryCondition())
            .orderBy(INDUSTRIES.CODE.asc(), INDUSTRIES.ID.asc())
            .fetch { record ->
                BidNoticeConstructionCapabilityCurrentIndustry(
                    normalizedName = required(record[INDUSTRIES.NORMALIZED_NAME], "업종 reference target 정규화 이름이 없습니다."),
                    target = toTarget(record),
                )
            }

    private fun loadBidNoticeOfficialSuccessorMappings(): List<IndustryReferenceMappingReadModel> =
        dsl
            .select(
                INDUSTRY_REFERENCE_MAPPINGS.ID,
                INDUSTRY_REFERENCE_MAPPINGS.LEGAL_REGIME,
                INDUSTRY_REFERENCE_MAPPINGS.SOURCE_SYSTEM,
                INDUSTRY_REFERENCE_MAPPINGS.SOURCE_CODE,
                INDUSTRY_REFERENCE_MAPPINGS.NORMALIZED_SOURCE_NAME,
                INDUSTRY_REFERENCE_MAPPINGS.MAPPING_KIND,
                INDUSTRY_REFERENCE_MAPPINGS.DISPLAY_SUBCATEGORY_NAME,
                INDUSTRY_REFERENCE_MAPPINGS.AUTHORITY_NAME,
                INDUSTRY_REFERENCE_MAPPINGS.AUTHORITY_URL,
                INDUSTRY_REFERENCE_MAPPINGS.EFFECTIVE_FROM,
                INDUSTRY_REFERENCE_MAPPINGS.MAPPING_VERSION,
                INDUSTRIES.ID,
                INDUSTRIES.CODE,
                INDUSTRIES.NAME,
            ).from(INDUSTRY_REFERENCE_MAPPINGS)
            .join(INDUSTRIES)
            .on(INDUSTRIES.ID.eq(INDUSTRY_REFERENCE_MAPPINGS.TARGET_INDUSTRY_ID))
            .where(activeIndustryCondition())
            .and(INDUSTRY_REFERENCE_MAPPINGS.IS_ACTIVE.isTrue)
            .and(INDUSTRY_REFERENCE_MAPPINGS.IS_DETERMINISTIC.isTrue)
            .and(INDUSTRY_REFERENCE_MAPPINGS.DELETED_AT.isNull)
            .and(
                INDUSTRY_REFERENCE_MAPPINGS.SOURCE_SYSTEM.`in`(
                    IndustryReferenceSourceSystem.G2B_NOTICE.name,
                    IndustryReferenceSourceSystem.COMMON.name,
                ),
            ).and(INDUSTRY_REFERENCE_MAPPINGS.MAPPING_KIND.eq(IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR.name))
            .orderBy(
                INDUSTRY_REFERENCE_MAPPINGS.SOURCE_SYSTEM.asc(),
                INDUSTRY_REFERENCE_MAPPINGS.NORMALIZED_SOURCE_NAME.asc(),
                INDUSTRY_REFERENCE_MAPPINGS.SOURCE_CODE.asc().nullsFirst(),
                INDUSTRIES.CODE.asc(),
                INDUSTRIES.ID.asc(),
                INDUSTRY_REFERENCE_MAPPINGS.ID.asc(),
            ).fetch(::toMapping)

    /** semantic target/subcategory를 dedupe한 뒤 ambiguity 판단에 필요한 두 의미만 읽는다. */
    private fun findSemanticSuccessors(condition: Condition): List<IndustryReferenceMappingReadModel> {
        val semanticMappingIds =
            dsl
                .select(DSL.min(INDUSTRY_REFERENCE_MAPPINGS.ID))
                .from(INDUSTRY_REFERENCE_MAPPINGS)
                .join(INDUSTRIES)
                .on(INDUSTRIES.ID.eq(INDUSTRY_REFERENCE_MAPPINGS.TARGET_INDUSTRY_ID))
                .where(condition)
                .groupBy(
                    INDUSTRY_REFERENCE_MAPPINGS.TARGET_INDUSTRY_ID,
                    INDUSTRY_REFERENCE_MAPPINGS.DISPLAY_SUBCATEGORY_NAME,
                ).orderBy(
                    INDUSTRY_REFERENCE_MAPPINGS.TARGET_INDUSTRY_ID.asc(),
                    INDUSTRY_REFERENCE_MAPPINGS.DISPLAY_SUBCATEGORY_NAME.asc(),
                ).limit(AMBIGUITY_READ_LIMIT)

        return dsl
            .select(
                INDUSTRY_REFERENCE_MAPPINGS.ID,
                INDUSTRY_REFERENCE_MAPPINGS.LEGAL_REGIME,
                INDUSTRY_REFERENCE_MAPPINGS.SOURCE_SYSTEM,
                INDUSTRY_REFERENCE_MAPPINGS.SOURCE_CODE,
                INDUSTRY_REFERENCE_MAPPINGS.NORMALIZED_SOURCE_NAME,
                INDUSTRY_REFERENCE_MAPPINGS.MAPPING_KIND,
                INDUSTRY_REFERENCE_MAPPINGS.DISPLAY_SUBCATEGORY_NAME,
                INDUSTRY_REFERENCE_MAPPINGS.AUTHORITY_NAME,
                INDUSTRY_REFERENCE_MAPPINGS.AUTHORITY_URL,
                INDUSTRY_REFERENCE_MAPPINGS.EFFECTIVE_FROM,
                INDUSTRY_REFERENCE_MAPPINGS.MAPPING_VERSION,
                INDUSTRIES.ID,
                INDUSTRIES.CODE,
                INDUSTRIES.NAME,
            ).from(INDUSTRY_REFERENCE_MAPPINGS)
            .join(INDUSTRIES)
            .on(INDUSTRIES.ID.eq(INDUSTRY_REFERENCE_MAPPINGS.TARGET_INDUSTRY_ID))
            .where(INDUSTRY_REFERENCE_MAPPINGS.ID.`in`(semanticMappingIds))
            .orderBy(
                INDUSTRY_REFERENCE_MAPPINGS.TARGET_INDUSTRY_ID.asc(),
                INDUSTRY_REFERENCE_MAPPINGS.DISPLAY_SUBCATEGORY_NAME.asc(),
                INDUSTRY_REFERENCE_MAPPINGS.ID.asc(),
            ).fetch(::toMapping)
    }

    /** active deterministic generic successor를 legal regime 추정 없이 한 source scope로 제한한다. */
    private fun unknownRegimeSuccessorCondition(query: UnknownRegimeOfficialSuccessorQuery): Condition =
        activeOfficialSuccessorCondition(query.sourceSystem.name, query.normalizedSourceName)
            .and(INDUSTRY_REFERENCE_MAPPINGS.SOURCE_CODE.isNull)

    private fun activeOfficialSuccessorCondition(
        sourceSystem: String,
        normalizedSourceName: String,
    ): Condition =
        activeIndustryCondition()
            .and(INDUSTRY_REFERENCE_MAPPINGS.IS_ACTIVE.isTrue)
            .and(INDUSTRY_REFERENCE_MAPPINGS.IS_DETERMINISTIC.isTrue)
            .and(INDUSTRY_REFERENCE_MAPPINGS.DELETED_AT.isNull)
            .and(INDUSTRY_REFERENCE_MAPPINGS.SOURCE_SYSTEM.eq(sourceSystem))
            .and(INDUSTRY_REFERENCE_MAPPINGS.NORMALIZED_SOURCE_NAME.eq(normalizedSourceName))
            .and(INDUSTRY_REFERENCE_MAPPINGS.MAPPING_KIND.eq(IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR.name))

    private fun activeIndustryCondition(): Condition =
        INDUSTRIES.CODE.isNotNull
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .and(INDUSTRIES.DELETED_AT.isNull)

    /** query의 명시적 match mode를 source_code exact 또는 NULL 조건으로 변환한다. */
    private fun sourceCodeCondition(query: IndustryReferenceMappingQuery): Condition =
        when (query.sourceCodeMatchMode) {
            IndustryReferenceSourceCodeMatchMode.EXACT ->
                INDUSTRY_REFERENCE_MAPPINGS.SOURCE_CODE.eq(
                    required(query.sourceCode, "업종 reference exact source code가 없습니다."),
                )

            IndustryReferenceSourceCodeMatchMode.GENERIC -> INDUSTRY_REFERENCE_MAPPINGS.SOURCE_CODE.isNull
        }

    private fun toTarget(record: Record): IndustryReferenceTargetReadModel =
        IndustryReferenceTargetReadModel(
            id = required(record[INDUSTRIES.ID], "업종 reference target ID가 없습니다."),
            code = required(record[INDUSTRIES.CODE], "업종 reference target code가 없습니다."),
            name = required(record[INDUSTRIES.NAME], "업종 reference target 이름이 없습니다."),
        )

    private fun toMapping(record: Record): IndustryReferenceMappingReadModel =
        IndustryReferenceMappingReadModel(
            id = required(record[INDUSTRY_REFERENCE_MAPPINGS.ID], "업종 reference mapping ID가 없습니다."),
            legalRegime = enumValue(record[INDUSTRY_REFERENCE_MAPPINGS.LEGAL_REGIME], "업종 reference 법적 제도 값이 올바르지 않습니다."),
            sourceSystem = enumValue(record[INDUSTRY_REFERENCE_MAPPINGS.SOURCE_SYSTEM], "업종 reference source 값이 올바르지 않습니다."),
            sourceCode = record[INDUSTRY_REFERENCE_MAPPINGS.SOURCE_CODE],
            normalizedSourceName =
                required(record[INDUSTRY_REFERENCE_MAPPINGS.NORMALIZED_SOURCE_NAME], "업종 reference 정규화 이름이 없습니다."),
            kind = enumValue(record[INDUSTRY_REFERENCE_MAPPINGS.MAPPING_KIND], "업종 reference mapping 종류가 올바르지 않습니다."),
            target = toTarget(record),
            displaySubcategoryName = record[INDUSTRY_REFERENCE_MAPPINGS.DISPLAY_SUBCATEGORY_NAME],
            authorityName = required(record[INDUSTRY_REFERENCE_MAPPINGS.AUTHORITY_NAME], "업종 reference 근거 이름이 없습니다."),
            authorityUrl = required(record[INDUSTRY_REFERENCE_MAPPINGS.AUTHORITY_URL], "업종 reference 근거 URL이 없습니다."),
            effectiveFrom = required(record[INDUSTRY_REFERENCE_MAPPINGS.EFFECTIVE_FROM], "업종 reference 적용일이 없습니다."),
            mappingVersion = required(record[INDUSTRY_REFERENCE_MAPPINGS.MAPPING_VERSION], "업종 reference mapping version이 없습니다."),
        )

    /** DB 필수값 누락을 persistence 내부 오류로 변환한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** DB enum 문자열 누락·불일치를 원문 노출 없는 persistence 내부 오류로 변환한다. */
    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T =
        runCatching { enumValueOf<T>(required(value, message)) }
            .getOrElse { persistenceError(message) }

    /** 손상되거나 예상과 다른 DB 조회 결과를 공통 내부 오류로 만든다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        /** current name과 mapping은 두 번째 고유 target부터 ambiguous이므로 두 row면 판단에 충분하다. */
        const val AMBIGUITY_READ_LIMIT = 2
    }
}
