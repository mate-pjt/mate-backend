package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.adapter.out.persistence.industry.mapper.toIndustryCategoryReadModel
import kr.co.mate.mate_api.adapter.out.persistence.industry.mapper.toIndustryMasterReadModel
import kr.co.mate.mate_api.application.port.out.industry.IndustryMasterPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryMasterSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterSaveResult
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_CATEGORIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_CATEGORY_MAPPINGS
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Query
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/**
 * 업종 마스터를 PostgreSQL에 저장하고 조회하는 jOOQ persistence adapter다.
 *
 * application service는 IndustryMasterPort만 바라보고,
 * code 기반 upsert, soft-delete skip, 업종-대분류 매핑 동기화 같은 DB 정책은 이 adapter 안에서 처리한다.
 */
@Repository
class IndustryMasterPersistenceAdapter(
    private val dsl: DSLContext,
) : IndustryMasterPort {
    /**
     * 업종 마스터 목록을 code 기준으로 저장하거나 갱신한다.
     *
     * soft-deleted 업종은 운영자가 숨긴 데이터로 보고 자동 복구하지 않는다.
     * command의 categoryCodes는 현재 업종이 노출될 Mate 대분류 목록으로 보고 매핑을 동기화한다.
     */
    override fun saveAll(
        commands: List<IndustryMasterSaveCommand>,
        savedAt: OffsetDateTime,
    ): IndustryMasterSaveResult {
        if (commands.isEmpty()) {
            return IndustryMasterSaveResult(
                requestedCount = 0,
                insertedCount = 0,
                updatedCount = 0,
                skippedDeletedCount = 0,
            )
        }

        val uniqueCommands = commands.associateBy { it.code }.values.toList()
        val existingRows = findExistingRowsIncludingDeleted(uniqueCommands.map { it.code })
        val deletedCodes = existingRows.filterValues { it.deletedAt != null }.keys
        val activeExistingCodes = existingRows.filterValues { it.deletedAt == null }.keys
        val savableCommands = uniqueCommands.filterNot { it.code in deletedCodes }

        if (savableCommands.isNotEmpty()) {
            dsl.batch(savableCommands.map { it.toUpsertIndustryQuery(savedAt) }).execute()
            syncCategoryMappings(savableCommands, savedAt)
        }

        return IndustryMasterSaveResult(
            requestedCount = commands.size,
            insertedCount = savableCommands.count { it.code !in activeExistingCodes },
            updatedCount = savableCommands.count { it.code in activeExistingCodes },
            skippedDeletedCount = uniqueCommands.count { it.code in deletedCodes },
        )
    }

    /**
     * 업종 코드로 active 업종 한 건을 조회한다.
     */
    override fun findByCode(code: String): IndustryMasterReadModel? {
        val industry =
            dsl
                .selectFrom(INDUSTRIES)
                .where(INDUSTRIES.CODE.eq(code))
                .and(INDUSTRIES.DELETED_AT.isNull)
                .fetchOne()
                ?: return null

        val industryId = required(industry.id, "저장된 업종 id가 없습니다. code=$code")
        val categoryCodes = findActiveCategoryCodes(industryId)

        return industry.toIndustryMasterReadModel(categoryCodes)
    }

    /**
     * Mate 화면용 업종 대분류 목록을 정렬 순서대로 조회한다.
     */
    override fun findCategories(): List<IndustryCategoryReadModel> =
        dsl
            .selectFrom(INDUSTRY_CATEGORIES)
            .where(INDUSTRY_CATEGORIES.DELETED_AT.isNull)
            .orderBy(INDUSTRY_CATEGORIES.SORT_ORDER.asc(), INDUSTRY_CATEGORIES.ID.asc())
            .fetch { it.toIndustryCategoryReadModel() }

    private fun findExistingRowsIncludingDeleted(codes: List<String>): Map<String, ExistingIndustryRow> =
        dsl
            .select(INDUSTRIES.CODE, INDUSTRIES.ID, INDUSTRIES.DELETED_AT)
            .from(INDUSTRIES)
            .where(INDUSTRIES.CODE.`in`(codes))
            .fetch { record ->
                ExistingIndustryRow(
                    code = required(record[INDUSTRIES.CODE], "저장된 업종 코드가 없습니다."),
                    id = required(record[INDUSTRIES.ID], "저장된 업종 id가 없습니다."),
                    deletedAt = record[INDUSTRIES.DELETED_AT],
                )
            }.associateBy { it.code }

    private fun IndustryMasterSaveCommand.toUpsertIndustryQuery(savedAt: OffsetDateTime): Query =
        dsl
            .insertInto(INDUSTRIES)
            .set(INDUSTRIES.CODE, code)
            .set(INDUSTRIES.NAME, name)
            .set(INDUSTRIES.CLASSIFICATION_CODE, classificationCode)
            .set(INDUSTRIES.CLASSIFICATION_NAME, classificationName)
            .set(INDUSTRIES.BASE_LAW_NAME, baseLawName)
            .set(INDUSTRIES.BASE_LAW_ARTICLE, baseLawArticle)
            .set(INDUSTRIES.BASE_LAW_URL, baseLawUrl)
            .set(INDUSTRIES.RELATED_REGULATION, relatedRegulation)
            .set(INDUSTRIES.INCLUDED_LICENSE_TEXT, includedLicenseText)
            .set(INDUSTRIES.IS_ACTIVE, isActive)
            .set(INDUSTRIES.REGISTERED_AT, registeredAt)
            .set(INDUSTRIES.CHANGED_AT, changedAt)
            .set(INDUSTRIES.CREATED_AT, savedAt)
            .set(INDUSTRIES.UPDATED_AT, savedAt)
            .onConflict(INDUSTRIES.CODE)
            .doUpdate()
            .set(INDUSTRIES.NAME, name)
            .set(INDUSTRIES.CLASSIFICATION_CODE, classificationCode)
            .set(INDUSTRIES.CLASSIFICATION_NAME, classificationName)
            .set(INDUSTRIES.BASE_LAW_NAME, baseLawName)
            .set(INDUSTRIES.BASE_LAW_ARTICLE, baseLawArticle)
            .set(INDUSTRIES.BASE_LAW_URL, baseLawUrl)
            .set(INDUSTRIES.RELATED_REGULATION, relatedRegulation)
            .set(INDUSTRIES.INCLUDED_LICENSE_TEXT, includedLicenseText)
            .set(INDUSTRIES.IS_ACTIVE, isActive)
            .set(INDUSTRIES.REGISTERED_AT, registeredAt)
            .set(INDUSTRIES.CHANGED_AT, changedAt)
            .set(INDUSTRIES.UPDATED_AT, savedAt)

    private fun syncCategoryMappings(
        commands: List<IndustryMasterSaveCommand>,
        savedAt: OffsetDateTime,
    ) {
        val industryIdsByCode = findActiveIndustryIds(commands.map { it.code })
        val categoryIdsByCode = findActiveCategoryIds(commands.flatMap { it.categoryCodes }.distinct())
        val queries =
            commands.flatMap { command ->
                val industryId = required(industryIdsByCode[command.code], "저장된 업종을 다시 조회할 수 없습니다. code=${command.code}")
                val categoryIds = command.categoryCodes.map { categoryIdsByCode.requiredCategoryId(it, command.code) }.distinct()

                buildCategoryMappingSyncQueries(industryId, categoryIds, savedAt)
            }

        if (queries.isNotEmpty()) {
            dsl.batch(queries).execute()
        }
    }

    private fun buildCategoryMappingSyncQueries(
        industryId: Long,
        categoryIds: List<Long>,
        savedAt: OffsetDateTime,
    ): List<Query> {
        val deactivateQuery =
            dsl
                .update(INDUSTRY_CATEGORY_MAPPINGS)
                .set(INDUSTRY_CATEGORY_MAPPINGS.DELETED_AT, savedAt)
                .set(INDUSTRY_CATEGORY_MAPPINGS.UPDATED_AT, savedAt)
                .where(INDUSTRY_CATEGORY_MAPPINGS.INDUSTRY_ID.eq(industryId))
                .and(INDUSTRY_CATEGORY_MAPPINGS.DELETED_AT.isNull)
                .let { query ->
                    if (categoryIds.isEmpty()) {
                        query
                    } else {
                        query.and(INDUSTRY_CATEGORY_MAPPINGS.CATEGORY_ID.notIn(categoryIds))
                    }
                }

        val upsertQueries =
            categoryIds.map { categoryId ->
                dsl
                    .insertInto(INDUSTRY_CATEGORY_MAPPINGS)
                    .set(INDUSTRY_CATEGORY_MAPPINGS.INDUSTRY_ID, industryId)
                    .set(INDUSTRY_CATEGORY_MAPPINGS.CATEGORY_ID, categoryId)
                    .set(INDUSTRY_CATEGORY_MAPPINGS.CREATED_AT, savedAt)
                    .set(INDUSTRY_CATEGORY_MAPPINGS.UPDATED_AT, savedAt)
                    .onConflict(INDUSTRY_CATEGORY_MAPPINGS.INDUSTRY_ID, INDUSTRY_CATEGORY_MAPPINGS.CATEGORY_ID)
                    .doUpdate()
                    .set(INDUSTRY_CATEGORY_MAPPINGS.DELETED_AT, null as OffsetDateTime?)
                    .set(INDUSTRY_CATEGORY_MAPPINGS.UPDATED_AT, savedAt)
            }

        return listOf(deactivateQuery) + upsertQueries
    }

    private fun findActiveIndustryIds(codes: List<String>): Map<String, Long> =
        dsl
            .select(INDUSTRIES.CODE, INDUSTRIES.ID)
            .from(INDUSTRIES)
            .where(INDUSTRIES.CODE.`in`(codes))
            .and(INDUSTRIES.DELETED_AT.isNull)
            .fetchMap(INDUSTRIES.CODE, INDUSTRIES.ID)
            .mapKeys { required(it.key, "저장된 업종 코드가 없습니다.") }
            .mapValues { required(it.value, "저장된 업종 id가 없습니다.") }

    private fun findActiveCategoryIds(categoryCodes: List<String>): Map<String, Long> {
        if (categoryCodes.isEmpty()) {
            return emptyMap()
        }

        return dsl
            .select(INDUSTRY_CATEGORIES.CODE, INDUSTRY_CATEGORIES.ID)
            .from(INDUSTRY_CATEGORIES)
            .where(INDUSTRY_CATEGORIES.CODE.`in`(categoryCodes))
            .and(INDUSTRY_CATEGORIES.DELETED_AT.isNull)
            .fetchMap(INDUSTRY_CATEGORIES.CODE, INDUSTRY_CATEGORIES.ID)
            .mapKeys { required(it.key, "저장된 업종 대분류 코드가 없습니다.") }
            .mapValues { required(it.value, "저장된 업종 대분류 id가 없습니다.") }
    }

    private fun findActiveCategoryCodes(industryId: Long): List<String> =
        dsl
            .select(INDUSTRY_CATEGORIES.CODE)
            .from(INDUSTRY_CATEGORY_MAPPINGS)
            .join(INDUSTRY_CATEGORIES)
            .on(INDUSTRY_CATEGORIES.ID.eq(INDUSTRY_CATEGORY_MAPPINGS.CATEGORY_ID))
            .where(INDUSTRY_CATEGORY_MAPPINGS.INDUSTRY_ID.eq(industryId))
            .and(INDUSTRY_CATEGORY_MAPPINGS.DELETED_AT.isNull)
            .and(INDUSTRY_CATEGORIES.DELETED_AT.isNull)
            .orderBy(INDUSTRY_CATEGORIES.SORT_ORDER.asc(), INDUSTRY_CATEGORIES.ID.asc())
            .fetch(INDUSTRY_CATEGORIES.CODE)
            .filterNotNull()

    private fun Map<String, Long>.requiredCategoryId(
        categoryCode: String,
        industryCode: String,
    ): Long =
        this[categoryCode]
            ?: throw MateException(
                IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE,
                "존재하지 않는 Mate 대분류 코드입니다. industryCode=$industryCode, categoryCode=$categoryCode",
            )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(IndustryErrorCode.INVALID_INDUSTRY_CODE, message)

    private data class ExistingIndustryRow(
        val code: String,
        val id: Long,
        val deletedAt: OffsetDateTime?,
    )
}
