package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.adapter.out.persistence.industry.mapper.toIndustryCategoryReadModel
import kr.co.mate.mate_api.adapter.out.persistence.industry.mapper.toIndustryFilterCategoryReadModel
import kr.co.mate.mate_api.adapter.out.persistence.industry.mapper.toIndustryMasterReadModel
import kr.co.mate.mate_api.adapter.out.persistence.industry.mapper.toIndustrySearchItemReadModel
import kr.co.mate.mate_api.application.port.out.industry.IndustryMasterPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryMasterSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.query.IndustrySearchPortQuery
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryFilterCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterSaveResult
import kr.co.mate.mate_api.application.port.out.industry.result.IndustrySearchReadModel
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_CATEGORIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_CATEGORY_MAPPINGS
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Query
import org.jooq.impl.DSL.countDistinct
import org.jooq.impl.DSL.lower
import org.jooq.impl.DSL.noCondition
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
    dsl: DSLContext,
) : IndustryMasterPort {
    private val dsl = dsl.privateIndustryContext()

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
                savedIndustryCodes = emptyList(),
            )
        }

        // 관계 정규화와 공고 보강이 사용하는 코드순 잠금 순서에 맞춰 upsert도 정렬한다.
        val uniqueCommands = commands.associateBy { it.code }.values.sortedBy { it.code }
        if (uniqueCommands.any { it.sourcePayloadId != null }) {
            return saveSourceCommands(uniqueCommands, commands.size, savedAt)
        }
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
            savedIndustryCodes = savableCommands.map { it.code }.distinct(),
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

    /**
     * 사용자 업종 필터 화면에 보여줄 대분류와 대분류별 active 업종 수를 조회한다.
     */
    override fun findFilterCategories(): List<IndustryFilterCategoryReadModel> =
        dsl
            .select(
                INDUSTRY_CATEGORIES.CODE,
                INDUSTRY_CATEGORIES.NAME,
                INDUSTRY_CATEGORIES.DISPLAY_MODE,
                INDUSTRY_CATEGORIES.SORT_ORDER,
                countDistinct(INDUSTRIES.ID).`as`(INDUSTRY_COUNT_ALIAS),
            ).from(INDUSTRY_CATEGORIES)
            .leftJoin(INDUSTRY_CATEGORY_MAPPINGS)
            .on(INDUSTRY_CATEGORY_MAPPINGS.CATEGORY_ID.eq(INDUSTRY_CATEGORIES.ID))
            .and(INDUSTRY_CATEGORY_MAPPINGS.DELETED_AT.isNull)
            .leftJoin(INDUSTRIES)
            .on(INDUSTRIES.ID.eq(INDUSTRY_CATEGORY_MAPPINGS.INDUSTRY_ID))
            .and(INDUSTRIES.DELETED_AT.isNull)
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .where(INDUSTRY_CATEGORIES.DELETED_AT.isNull)
            .and(INDUSTRY_CATEGORIES.IS_ACTIVE.isTrue)
            .and(INDUSTRY_CATEGORIES.DISPLAY_MODE.`in`(FILTER_CATEGORY_DISPLAY_MODES))
            .groupBy(
                INDUSTRY_CATEGORIES.ID,
                INDUSTRY_CATEGORIES.CODE,
                INDUSTRY_CATEGORIES.NAME,
                INDUSTRY_CATEGORIES.DISPLAY_MODE,
                INDUSTRY_CATEGORIES.SORT_ORDER,
            ).orderBy(INDUSTRY_CATEGORIES.SORT_ORDER.asc(), INDUSTRY_CATEGORIES.ID.asc())
            .fetch { it.toIndustryFilterCategoryReadModel() }

    /**
     * 사용자 업종 필터 화면에 보여줄 업종 목록을 조회한다.
     *
     * categoryCode가 없으면 화면의 `전체` 선택으로 보고 전체 active 업종을 조회한다.
     */
    override fun searchIndustries(query: IndustrySearchPortQuery): IndustrySearchReadModel {
        val records =
            dsl
                .selectDistinct(
                    INDUSTRIES.ID,
                    INDUSTRIES.CODE,
                    INDUSTRIES.NAME,
                    INDUSTRIES.CLASSIFICATION_CODE,
                    INDUSTRIES.CLASSIFICATION_NAME,
                ).from(INDUSTRIES)
                .let { step ->
                    if (query.categoryCode == null) {
                        step
                    } else {
                        step
                            .join(INDUSTRY_CATEGORY_MAPPINGS)
                            .on(INDUSTRY_CATEGORY_MAPPINGS.INDUSTRY_ID.eq(INDUSTRIES.ID))
                            .and(INDUSTRY_CATEGORY_MAPPINGS.DELETED_AT.isNull)
                            .join(INDUSTRY_CATEGORIES)
                            .on(INDUSTRY_CATEGORIES.ID.eq(INDUSTRY_CATEGORY_MAPPINGS.CATEGORY_ID))
                            .and(INDUSTRY_CATEGORIES.DELETED_AT.isNull)
                            .and(INDUSTRY_CATEGORIES.IS_ACTIVE.isTrue)
                            .and(INDUSTRY_CATEGORIES.CODE.eq(query.categoryCode))
                    }
                }.where(activeIndustryCondition())
                .and(keywordCondition(query.keyword))
                .orderBy(INDUSTRIES.NAME.asc(), INDUSTRIES.CODE.asc())
                .fetch()

        val categoryCodesByIndustryId = findActiveCategoryCodesByIndustryIds(records.mapNotNull { it[INDUSTRIES.ID] })
        val items = records.map { it.toIndustrySearchItemReadModel(categoryCodesByIndustryId) }

        return IndustrySearchReadModel(
            items = items,
            totalCount = items.size,
        )
    }

    /** 기존 행은 코드순으로 잠그고 신규 코드 경합은 조건부 upsert로 최신 입력만 반영한다. */
    private fun saveSourceCommands(
        commands: List<IndustryMasterSaveCommand>,
        requestedCount: Int,
        savedAt: OffsetDateTime,
    ): IndustryMasterSaveResult {
        check(commands.all { it.sourcePayloadId != null && it.sourceFetchedAt != null })
        check(commands.size == requestedCount)
        findExistingRowsIncludingDeleted(commands.map { it.code })
        val tuples =
            commands.joinToString(",") {
                "(?::text,?::text,?::text,?::text,?::text,?::text,?::text,?::text,?::text,?::boolean,?::timestamptz,?::timestamptz,?::bigint,?::timestamptz,?::boolean)"
            }
        val bindings: List<Any?> =
            commands.flatMap {
                listOf<Any?>(
                    it.code,
                    it.name,
                    it.classificationCode,
                    it.classificationName,
                    it.baseLawName,
                    it.baseLawArticle,
                    it.baseLawUrl,
                    it.relatedRegulation,
                    it.includedLicenseText,
                    it.isActive,
                    it.registeredAt,
                    it.changedAt,
                    it.sourcePayloadId,
                    it.sourceFetchedAt,
                    it.includedLicenseTextValid,
                )
            } + listOf(savedAt, savedAt)
        // 실제 RETURNING으로 삽입/수정을 구분해 새 코드 동시 삽입도 저장 성과로 과장하지 않는다.
        val applied =
            dsl.fetch(
                """
                WITH incoming(code,name,classification_code,classification_name,base_law_name,base_law_article,base_law_url,
                    related_regulation,included_license_text,is_active,registered_at,changed_at,last_source_payload_id,source_fetched_at,text_valid)
                AS (VALUES $tuples)
                INSERT INTO industries (code,name,classification_code,classification_name,base_law_name,base_law_article,base_law_url,
                    related_regulation,included_license_text,is_active,registered_at,changed_at,last_source_payload_id,source_fetched_at,created_at,updated_at)
                SELECT code,name,classification_code,classification_name,base_law_name,base_law_article,base_law_url,
                    related_regulation,included_license_text,is_active,registered_at,changed_at,last_source_payload_id,source_fetched_at,?::timestamptz,?::timestamptz
                FROM incoming ORDER BY code
                ON CONFLICT (code) DO UPDATE SET name=EXCLUDED.name,classification_code=EXCLUDED.classification_code,
                    classification_name=EXCLUDED.classification_name,base_law_name=EXCLUDED.base_law_name,
                    base_law_article=EXCLUDED.base_law_article,base_law_url=EXCLUDED.base_law_url,related_regulation=EXCLUDED.related_regulation,
                    included_license_text=CASE WHEN (SELECT text_valid FROM incoming WHERE incoming.code=EXCLUDED.code)
                        THEN EXCLUDED.included_license_text ELSE industries.included_license_text END,
                    is_active=EXCLUDED.is_active,registered_at=EXCLUDED.registered_at,changed_at=EXCLUDED.changed_at,
                    last_source_payload_id=EXCLUDED.last_source_payload_id,source_fetched_at=EXCLUDED.source_fetched_at,updated_at=EXCLUDED.updated_at
                WHERE industries.deleted_at IS NULL AND (
                    EXCLUDED.source_fetched_at > COALESCE(industries.source_fetched_at,industries.updated_at)
                    OR (industries.last_source_payload_id IS NOT NULL AND EXCLUDED.source_fetched_at=industries.source_fetched_at
                        AND EXCLUDED.last_source_payload_id>industries.last_source_payload_id)
                )
                RETURNING code,(xmax=0) AS inserted
                """.trimIndent(),
                *bindings.toTypedArray(),
            )
        val codes = applied.map { it.get("code", String::class.java)!! }.toSet()
        val after = findExistingRowsIncludingDeleted(commands.map { it.code })
        val deleted = commands.count { it.code !in codes && after[it.code]?.deletedAt != null }
        if (codes.isNotEmpty()) syncCategoryMappings(commands.filter { it.code in codes }, savedAt)
        val inserted = applied.count { it.get("inserted", Boolean::class.javaObjectType) == true }
        return IndustryMasterSaveResult(
            requestedCount,
            inserted,
            codes.size - inserted,
            deleted,
            codes.toList(),
            commands.size - codes.size - deleted,
        )
    }

    /** 삭제 상태 확인과 저장 사이의 경합을 막고 업종 코드순으로 잠근다. */
    private fun findExistingRowsIncludingDeleted(codes: List<String>): Map<String, ExistingIndustryRow> =
        dsl
            .select(INDUSTRIES.CODE, INDUSTRIES.ID, INDUSTRIES.DELETED_AT)
            .from(INDUSTRIES)
            .where(INDUSTRIES.CODE.`in`(codes))
            .orderBy(INDUSTRIES.CODE.asc())
            .forUpdate()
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

    private fun findActiveCategoryCodesByIndustryIds(industryIds: List<Long>): Map<Long, List<String>> {
        if (industryIds.isEmpty()) {
            return emptyMap()
        }

        return dsl
            .select(INDUSTRY_CATEGORY_MAPPINGS.INDUSTRY_ID, INDUSTRY_CATEGORIES.CODE)
            .from(INDUSTRY_CATEGORY_MAPPINGS)
            .join(INDUSTRY_CATEGORIES)
            .on(INDUSTRY_CATEGORIES.ID.eq(INDUSTRY_CATEGORY_MAPPINGS.CATEGORY_ID))
            .where(INDUSTRY_CATEGORY_MAPPINGS.INDUSTRY_ID.`in`(industryIds))
            .and(INDUSTRY_CATEGORY_MAPPINGS.DELETED_AT.isNull)
            .and(INDUSTRY_CATEGORIES.DELETED_AT.isNull)
            .and(INDUSTRY_CATEGORIES.IS_ACTIVE.isTrue)
            .orderBy(INDUSTRY_CATEGORIES.SORT_ORDER.asc(), INDUSTRY_CATEGORIES.ID.asc())
            .fetchGroups(INDUSTRY_CATEGORY_MAPPINGS.INDUSTRY_ID, INDUSTRY_CATEGORIES.CODE)
            .mapKeys { required(it.key, "저장된 업종 id가 없습니다.") }
            .mapValues { entry -> entry.value.filterNotNull() }
    }

    private fun activeIndustryCondition(): Condition =
        INDUSTRIES.DELETED_AT.isNull
            .and(INDUSTRIES.IS_ACTIVE.isTrue)

    private fun keywordCondition(keyword: String?): Condition =
        keyword
            ?.let { lower(INDUSTRIES.NAME).like(it.toLikeContainsPattern(), LIKE_ESCAPE_CHARACTER) }
            ?: noCondition()

    private fun String.toLikeContainsPattern(): String =
        buildString {
            append("%")
            this@toLikeContainsPattern.lowercase().forEach { character ->
                if (character in LIKE_WILDCARD_CHARACTERS) {
                    append(LIKE_ESCAPE_CHARACTER)
                }
                append(character)
            }
            append("%")
        }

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

    private companion object {
        private const val INDUSTRY_COUNT_ALIAS = "industry_count"
        private const val LIKE_ESCAPE_CHARACTER = '\\'
        private val LIKE_WILDCARD_CHARACTERS = setOf(LIKE_ESCAPE_CHARACTER, '%', '_')
        private val FILTER_CATEGORY_DISPLAY_MODES = listOf("VISIBLE", "SEARCH_ONLY")
    }
}
