package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionRelationPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSyncCommand
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryInclusionRelationSyncResult
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_INCLUSION_RELATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_INCLUSION_RELATION_SYNC_STATE
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Query
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

private const val SYNC_STATE_SINGLETON_ID: Short = 1

/**
 * 기준 업종별 inclsnLcns 허용 관계 전체 집합만 PostgreSQL과 동기화한다.
 */
@Repository
class IndustryInclusionRelationPersistenceAdapter(
    private val dsl: DSLContext,
) : IndustryInclusionRelationPort {
    override fun synchronize(
        sourcePayloadId: Long,
        commands: List<IndustryInclusionRelationSyncCommand>,
        synchronizedAt: OffsetDateTime,
    ): IndustryInclusionRelationSyncResult {
        if (commands.isEmpty()) {
            return IndustryInclusionRelationSyncResult(0, 0, 0)
        }

        val normalizedCommands = normalizeCommands(commands)
        val sourceIndustryIds = lockSourceIndustryIds(normalizedCommands.map { it.sourceIndustryCode })
        val preMarkerPayloadIdCutoff = findPreMarkerPayloadIdCutoff()
        val syncVersions = lockSyncVersions(sourceIndustryIds.values.toList(), sourcePayloadId)
        val existingRows = lockExistingRelations(sourceIndustryIds.values.toList())
        val rowsBySourceIndustryId = existingRows.groupBy(ExistingRelationRow::sourceIndustryId)

        val deactivateQueries = mutableListOf<Query>()
        val insertQueries = mutableListOf<Query>()
        val syncVersionQueries = mutableListOf<Query>()

        normalizedCommands.forEach { command ->
            val sourceIndustryId = sourceIndustryIds.required(command.sourceIndustryCode)
            val sourceRows = rowsBySourceIndustryId[sourceIndustryId].orEmpty()
            val sourcePayloadRows = sourceRows.filter { it.sourcePayloadId == sourcePayloadId }
            val activeRows = sourceRows.filter { it.deletedAt == null }
            val syncVersion = syncVersions[sourceIndustryId]

            if (syncVersion != null) {
                validateIdempotentReplay(command, sourcePayloadId, syncVersion, sourcePayloadRows)
                return@forEach
            }
            if (sourcePayloadId <= preMarkerPayloadIdCutoff) {
                persistenceError(
                    "V59 이전 업종 관계 원문에는 sync marker가 없어 replay할 수 없습니다. " +
                        "sourceIndustryCode=${command.sourceIndustryCode}, sourcePayloadId=$sourcePayloadId, " +
                        "preMarkerPayloadIdCutoff=$preMarkerPayloadIdCutoff",
                )
            }
            if (sourcePayloadRows.isNotEmpty()) {
                persistenceError(
                    "업종 관계 sync marker 없이 동일 원문 관계가 존재합니다. " +
                        "sourceIndustryCode=${command.sourceIndustryCode}, sourcePayloadId=$sourcePayloadId",
                )
            }

            activeRows.forEach { row -> deactivateQueries += row.toDeactivateQuery(synchronizedAt) }
            command.relations.forEach { relation ->
                insertQueries += relation.toInsertQuery(sourceIndustryId, sourcePayloadId, synchronizedAt)
            }
            syncVersionQueries += command.toInsertSyncVersionQuery(sourceIndustryId, sourcePayloadId, synchronizedAt)
        }

        executeExactlyOne(deactivateQueries, "업종 허용 관계 비활성화")
        executeExactlyOne(insertQueries, "업종 허용 관계 신규 저장")
        executeExactlyOne(syncVersionQueries, "업종 허용 관계 sync version 저장")

        return IndustryInclusionRelationSyncResult(
            synchronizedSourceCount = normalizedCommands.size,
            activeRelationCount = normalizedCommands.sumOf { it.relations.size },
            deactivatedRelationCount = deactivateQueries.size,
        )
    }

    private fun validateIdempotentReplay(
        command: IndustryInclusionRelationSyncCommand,
        sourcePayloadId: Long,
        syncVersion: SyncVersionRow,
        sourcePayloadRows: List<ExistingRelationRow>,
    ) {
        val sourcePayloadMatches = syncVersion.sourcePayloadId == sourcePayloadId
        val relationCountMatches = syncVersion.relationCount == command.relations.size
        val storedRelationCountMatches = sourcePayloadRows.size == syncVersion.relationCount
        val storedWholeSetMatches = sourcePayloadRows.matches(command.relations)
        if (!sourcePayloadMatches || !relationCountMatches || !storedRelationCountMatches || !storedWholeSetMatches) {
            persistenceError(
                "같은 업종 관계 원문 id의 whole-set이 저장 내용과 다릅니다. " +
                    "sourceIndustryCode=${command.sourceIndustryCode}, sourcePayloadId=$sourcePayloadId",
            )
        }
    }

    private fun List<ExistingRelationRow>.matches(relations: List<IndustryInclusionRelationSaveCommand>): Boolean {
        if (size != relations.size) return false
        val comparator =
            compareBy(RelationValue::sequenceNo, RelationValue::includedIndustryCode, RelationValue::includedIndustryName)
        val storedValues = map(ExistingRelationRow::value).sortedWith(comparator)
        val incomingValues = relations.map { it.toValue() }.sortedWith(comparator)
        return storedValues == incomingValues
    }

    private fun IndustryInclusionRelationSaveCommand.toValue(): RelationValue =
        RelationValue(sequenceNo, includedIndustryCode, includedIndustryName)

    private fun normalizeCommands(commands: List<IndustryInclusionRelationSyncCommand>): List<IndustryInclusionRelationSyncCommand> =
        commands
            .groupBy { it.sourceIndustryCode }
            .map { (sourceCode, duplicated) ->
                val first = duplicated.first()
                if (duplicated.any { it != first }) {
                    persistenceError("같은 기준 업종에 서로 다른 관계 집합이 전달됐습니다. sourceIndustryCode=$sourceCode")
                }
                first.copy(relations = normalizeRelations(sourceCode, first.relations))
            }.sortedBy { it.sourceIndustryCode }

    private fun normalizeRelations(
        sourceCode: String,
        relations: List<IndustryInclusionRelationSaveCommand>,
    ): List<IndustryInclusionRelationSaveCommand> =
        relations
            .groupBy { it.includedIndustryCode }
            .map { (includedCode, duplicated) ->
                val first = duplicated.first()
                if (duplicated.any { it != first }) {
                    persistenceError(
                        "같은 허용 업종 코드에 서로 다른 관계가 전달됐습니다. " +
                            "sourceIndustryCode=$sourceCode, includedIndustryCode=$includedCode",
                    )
                }
                first
            }.sortedWith(
                compareBy(
                    IndustryInclusionRelationSaveCommand::sequenceNo,
                    IndustryInclusionRelationSaveCommand::includedIndustryCode,
                ),
            )

    private fun lockSourceIndustryIds(sourceCodes: List<String>): Map<String, Long> {
        val rows =
            dsl
                .select(INDUSTRIES.CODE, INDUSTRIES.ID)
                .from(INDUSTRIES)
                .where(INDUSTRIES.CODE.`in`(sourceCodes))
                .and(INDUSTRIES.DELETED_AT.isNull)
                .orderBy(INDUSTRIES.CODE.asc())
                .forUpdate()
                .fetch()

        val ids =
            rows.associate { row ->
                val code = row[INDUSTRIES.CODE] ?: persistenceError("저장된 기준 업종 코드가 없습니다.")
                val id = row[INDUSTRIES.ID] ?: persistenceError("저장된 기준 업종 id가 없습니다. code=$code")
                code to id
            }
        val missingCodes = sourceCodes.toSet() - ids.keys
        if (missingCodes.isNotEmpty()) {
            persistenceError("관계 동기화 대상 active 업종을 찾을 수 없습니다. codes=${missingCodes.sorted()}")
        }
        return ids
    }

    private fun lockSyncVersions(
        sourceIndustryIds: List<Long>,
        sourcePayloadId: Long,
    ): Map<Long, SyncVersionRow> {
        val records =
            dsl
                .select(
                    INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.SOURCE_INDUSTRY_ID,
                    INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.SOURCE_PAYLOAD_ID,
                    INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.RELATION_COUNT,
                ).from(INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS)
                .where(INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.SOURCE_INDUSTRY_ID.`in`(sourceIndustryIds))
                .and(INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.SOURCE_PAYLOAD_ID.eq(sourcePayloadId))
                .orderBy(INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.SOURCE_INDUSTRY_ID.asc())
                .forUpdate()
                .fetch()

        val versions = linkedMapOf<Long, SyncVersionRow>()
        for (row in records) {
            val sourceIndustryId =
                row[INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.SOURCE_INDUSTRY_ID]
                    ?: persistenceError("업종 관계 sync version 기준 업종 id가 없습니다.")
            versions[sourceIndustryId] =
                SyncVersionRow(
                    sourcePayloadId =
                        row[INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.SOURCE_PAYLOAD_ID]
                            ?: persistenceError("업종 관계 sync version 원문 id가 없습니다."),
                    relationCount =
                        row[INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.RELATION_COUNT]
                            ?: persistenceError("업종 관계 sync version 관계 수가 없습니다."),
                )
        }
        return versions
    }

    private fun findPreMarkerPayloadIdCutoff(): Long {
        val row =
            dsl
                .select(INDUSTRY_INCLUSION_RELATION_SYNC_STATE.PRE_MARKER_PAYLOAD_ID_CUTOFF)
                .from(INDUSTRY_INCLUSION_RELATION_SYNC_STATE)
                .where(INDUSTRY_INCLUSION_RELATION_SYNC_STATE.SINGLETON_ID.eq(SYNC_STATE_SINGLETON_ID))
                .fetchOne()
                ?: persistenceError("업종 관계 sync state를 찾을 수 없습니다.")

        return row[INDUSTRY_INCLUSION_RELATION_SYNC_STATE.PRE_MARKER_PAYLOAD_ID_CUTOFF]
            ?: persistenceError("업종 관계 sync state의 payload cutoff가 없습니다.")
    }

    private fun lockExistingRelations(sourceIndustryIds: List<Long>): List<ExistingRelationRow> {
        val records =
            dsl
                .select(
                    INDUSTRY_INCLUSION_RELATIONS.ID,
                    INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID,
                    INDUSTRY_INCLUSION_RELATIONS.SOURCE_PAYLOAD_ID,
                    INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO,
                    INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_CODE,
                    INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_NAME,
                    INDUSTRY_INCLUSION_RELATIONS.DELETED_AT,
                ).from(INDUSTRY_INCLUSION_RELATIONS)
                .where(INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID.`in`(sourceIndustryIds))
                .orderBy(INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID.asc(), INDUSTRY_INCLUSION_RELATIONS.ID.asc())
                .forUpdate()
                .fetch()

        val relations = ArrayList<ExistingRelationRow>(records.size)
        for (row in records) {
            relations +=
                ExistingRelationRow(
                    id = row[INDUSTRY_INCLUSION_RELATIONS.ID] ?: persistenceError("저장된 업종 허용 관계 id가 없습니다."),
                    sourceIndustryId =
                        row[INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID]
                            ?: persistenceError("저장된 기준 업종 id가 없습니다."),
                    sourcePayloadId =
                        row[INDUSTRY_INCLUSION_RELATIONS.SOURCE_PAYLOAD_ID]
                            ?: persistenceError("저장된 업종 허용 관계 원문 id가 없습니다."),
                    sequenceNo =
                        row[INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO]
                            ?: persistenceError("저장된 업종 허용 관계 순번이 없습니다."),
                    includedIndustryCode =
                        row[INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_CODE]
                            ?: persistenceError("저장된 허용 업종 코드가 없습니다."),
                    includedIndustryName =
                        row[INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_NAME]
                            ?: persistenceError("저장된 허용 업종명이 없습니다."),
                    deletedAt = row[INDUSTRY_INCLUSION_RELATIONS.DELETED_AT],
                )
        }
        return relations
    }

    private fun ExistingRelationRow.toDeactivateQuery(synchronizedAt: OffsetDateTime): Query =
        dsl
            .update(INDUSTRY_INCLUSION_RELATIONS)
            .set(INDUSTRY_INCLUSION_RELATIONS.DELETED_AT, synchronizedAt)
            .set(INDUSTRY_INCLUSION_RELATIONS.UPDATED_AT, synchronizedAt)
            .where(INDUSTRY_INCLUSION_RELATIONS.ID.eq(id))
            .and(INDUSTRY_INCLUSION_RELATIONS.DELETED_AT.isNull)

    private fun IndustryInclusionRelationSaveCommand.toInsertQuery(
        sourceIndustryId: Long,
        sourcePayloadId: Long,
        synchronizedAt: OffsetDateTime,
    ): Query =
        dsl
            .insertInto(INDUSTRY_INCLUSION_RELATIONS)
            .set(INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID, sourceIndustryId)
            .set(INDUSTRY_INCLUSION_RELATIONS.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO, sequenceNo)
            .set(INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_CODE, includedIndustryCode)
            .set(INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_NAME, includedIndustryName)
            .set(INDUSTRY_INCLUSION_RELATIONS.CREATED_AT, synchronizedAt)
            .set(INDUSTRY_INCLUSION_RELATIONS.UPDATED_AT, synchronizedAt)

    private fun IndustryInclusionRelationSyncCommand.toInsertSyncVersionQuery(
        sourceIndustryId: Long,
        sourcePayloadId: Long,
        synchronizedAt: OffsetDateTime,
    ): Query =
        dsl
            .insertInto(INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS)
            .set(INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.SOURCE_INDUSTRY_ID, sourceIndustryId)
            .set(INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.RELATION_COUNT, relations.size)
            .set(INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.CREATED_AT, synchronizedAt)
            .set(INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS.UPDATED_AT, synchronizedAt)

    private fun executeExactlyOne(
        queries: List<Query>,
        operation: String,
    ) {
        if (queries.isEmpty()) return
        val unexpected = dsl.batch(queries).execute().firstOrNull { it != 1 }
        if (unexpected != null) {
            persistenceError("$operation 결과를 해석할 수 없습니다. affectedRows=$unexpected")
        }
    }

    private fun Map<String, Long>.required(code: String): Long = this[code] ?: persistenceError("관계 동기화 대상 업종 id가 없습니다. code=$code")

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class RelationValue(
        val sequenceNo: Int,
        val includedIndustryCode: String,
        val includedIndustryName: String,
    )

    private data class SyncVersionRow(
        val sourcePayloadId: Long,
        val relationCount: Int,
    )

    private data class ExistingRelationRow(
        val id: Long,
        val sourceIndustryId: Long,
        val sourcePayloadId: Long,
        val sequenceNo: Int,
        val includedIndustryCode: String,
        val includedIndustryName: String,
        val deletedAt: OffsetDateTime?,
    ) {
        val value: RelationValue = RelationValue(sequenceNo, includedIndustryCode, includedIndustryName)
    }
}
