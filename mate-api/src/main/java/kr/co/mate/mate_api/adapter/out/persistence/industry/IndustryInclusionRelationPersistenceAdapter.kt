package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionRelationPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSyncCommand
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryInclusionRelationSyncResult
import kr.co.mate.mate_api.domain.industry.IndustryInclusionRelationObservationPolicy
import kr.co.mate.mate_api.domain.industry.IndustryInclusionRelationObservationPolicy.Decision
import kr.co.mate.mate_api.domain.industry.IndustryInclusionRelationObservationPolicy.Observation
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_INCLUSION_RELATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_INCLUSION_RELATION_SYNC_STATE
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_INCLUSION_RELATION_SYNC_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Query
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

private const val SYNC_STATE_SINGLETON_ID: Short = 1

/**
 * 제한→허용 관측을 PostgreSQL에 보존한다. 기존 행의 원문·표시값은 수정하지 않아 공고의 복합 FK를 유지한다.
 */
@Repository
class IndustryInclusionRelationPersistenceAdapter(
    private val dsl: DSLContext,
) : IndustryInclusionRelationPort {
    // 모든 정규화가 같은 singleton부터 잠가 outer와 실제 제한 코드가 엇갈려도 교착하지 않게 한다.
    override fun lockForNormalization(industryCodes: Collection<String>) {
        requireTransaction()
        lockPreMarkerPayloadIdCutoff()
        lockIndustryIds(industryCodes)
    }

    override fun synchronize(
        sourcePayloadId: Long,
        sourceFetchedAt: OffsetDateTime,
        commands: List<IndustryInclusionRelationSyncCommand>,
        synchronizedAt: OffsetDateTime,
    ): IndustryInclusionRelationSyncResult {
        requireTransaction()
        val preMarkerPayloadIdCutoff = lockPreMarkerPayloadIdCutoff()
        validateSourceFetchedAt(sourcePayloadId, sourceFetchedAt)
        if (commands.isEmpty()) {
            return IndustryInclusionRelationSyncResult(0, 0, 0)
        }

        val normalizedCommands = normalizeCommands(commands)
        // 공통 행 → 코드순 업종 → 원문별 marker/관계 순서로 잠근 뒤 저장 근거를 대조한다.
        val sourceIndustryIds = lockIndustryIds(normalizedCommands.map { it.sourceIndustryCode })
        normalizedCommands.forEach { sourceIndustryIds.required(it.sourceIndustryCode) }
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
            val rowsByIncludedCode = sourceRows.groupBy { it.includedIndustryCode }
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

            // 입력에 있는 쌍만 정책으로 판단한다. SQL은 기존 근거를 남기고 새 관측 행을 추가한다.
            command.relations.forEach { relation ->
                val pairRows = rowsByIncludedCode[relation.includedIndustryCode].orEmpty()
                val active = pairRows.singleOrNull { it.deletedAt == null }
                val decision =
                    IndustryInclusionRelationObservationPolicy.decide(
                        incoming = Observation(sourcePayloadId, sourceFetchedAt, relation.includedIndustryName),
                        active = active?.observation,
                        history = pairRows.map { it.observation },
                    )
                if (decision == Decision.REPLACE_ACTIVE) {
                    deactivateQueries += requireNotNull(active).toDeactivateQuery(synchronizedAt)
                }
                insertQueries +=
                    relation.toInsertQuery(
                        sourceIndustryId,
                        sourcePayloadId,
                        synchronizedAt,
                        deletedAt = if (decision == Decision.INSERT_INACTIVE) synchronizedAt else null,
                    )
            }
            syncVersionQueries += command.toInsertSyncVersionQuery(sourceIndustryId, sourcePayloadId, synchronizedAt)
        }

        executeExactlyOne(deactivateQueries, "업종 허용 관계 비활성화")
        executeExactlyOne(insertQueries, "업종 허용 관계 신규 저장")
        executeExactlyOne(syncVersionQueries, "업종 허용 관계 sync version 저장")

        return IndustryInclusionRelationSyncResult(
            synchronizedSourceCount = normalizedCommands.size,
            activeRelationCount =
                dsl.fetchCount(
                    INDUSTRY_INCLUSION_RELATIONS,
                    INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID
                        .`in`(sourceIndustryIds.values)
                        .and(INDUSTRY_INCLUSION_RELATIONS.DELETED_AT.isNull),
                ),
            deactivatedRelationCount = deactivateQueries.size,
        )
    }

    /** marker와 원문별 전체 행을 검산한다. 과거 비활성 관측도 제외하지 않아야 정확한 재호출을 판별한다. */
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
                "같은 업종 관계 원문 id의 관측 목록이 저장 내용과 다릅니다. " +
                    "sourceIndustryCode=${command.sourceIndustryCode}, sourcePayloadId=$sourcePayloadId",
            )
        }
    }

    /** 동일 원문 재호출은 저장했던 순번과 코드·이름까지 정확하게 일치해야 한다. */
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

    /** 직접 호출도 source별 중복 관측을 합치되 충돌을 숨기지 않는다. */
    private fun normalizeCommands(commands: List<IndustryInclusionRelationSyncCommand>): List<IndustryInclusionRelationSyncCommand> =
        commands
            .groupBy { it.sourceIndustryCode }
            .map { (sourceCode, grouped) ->
                if (sourceCode.isBlank()) persistenceError("제한 업종 코드가 비어 있습니다.")
                IndustryInclusionRelationSyncCommand(sourceCode, normalizeRelations(sourceCode, grouped.flatMap { it.relations }))
            }.sortedBy { it.sourceIndustryCode }

    /** item 간 순번은 독립이므로 같은 쌍의 이름만 대조하고 최소 순번으로 합친다. */
    private fun normalizeRelations(
        sourceCode: String,
        relations: List<IndustryInclusionRelationSaveCommand>,
    ): List<IndustryInclusionRelationSaveCommand> =
        relations
            .groupBy { it.includedIndustryCode }
            .map { (includedCode, duplicated) ->
                if (includedCode.isBlank() ||
                    includedCode == sourceCode ||
                    duplicated.any { it.sequenceNo <= 0 || it.includedIndustryName.isBlank() } ||
                    duplicated.map { it.includedIndustryName }.distinct().size != 1
                ) {
                    persistenceError("제한·허용 관측이 유효하지 않습니다. sourceIndustryCode=$sourceCode")
                }
                duplicated.minBy { it.sequenceNo }
            }.sortedWith(
                compareBy(IndustryInclusionRelationSaveCommand::sequenceNo, IndustryInclusionRelationSaveCommand::includedIndustryCode),
            )

    /** 삭제 여부와 무관하게 존재하는 행을 코드순으로 잠그되, 반환값에는 삭제되지 않은 마스터만 포함한다. */
    private fun lockIndustryIds(sourceCodes: Collection<String>): Map<String, Long> =
        dsl
            .select(INDUSTRIES.CODE, INDUSTRIES.ID, INDUSTRIES.DELETED_AT)
            .from(INDUSTRIES)
            .where(INDUSTRIES.CODE.`in`(sourceCodes))
            .orderBy(INDUSTRIES.CODE.asc())
            .forUpdate()
            .fetch()
            .filter { it[INDUSTRIES.DELETED_AT] == null }
            .associate { row ->
                val code = row[INDUSTRIES.CODE] ?: persistenceError("저장된 제한 업종 코드가 없습니다.")
                code to (row[INDUSTRIES.ID] ?: persistenceError("저장된 제한 업종 id가 없습니다."))
            }

    /** 실제 JDBC transaction이 없으면 행 잠금과 여러 쓰기의 원자성을 보장할 수 없어 시작 전에 거절한다. */
    private fun requireTransaction() {
        if (dsl.connectionResult { it.autoCommit }) persistenceError("업종 관계 저장에는 호출자 transaction이 필요합니다.")
    }

    /** DB에 먼저 저장된 원문의 수집 순간을 대조해 재전송 시각으로 최신성을 꾸미지 못하게 한다. */
    private fun validateSourceFetchedAt(
        sourcePayloadId: Long,
        sourceFetchedAt: OffsetDateTime,
    ) {
        val stored =
            dsl
                .select(INDUSTRY_SOURCE_PAYLOADS.FETCHED_AT)
                .from(INDUSTRY_SOURCE_PAYLOADS)
                .where(INDUSTRY_SOURCE_PAYLOADS.ID.eq(sourcePayloadId))
                .fetchOne(INDUSTRY_SOURCE_PAYLOADS.FETCHED_AT)
        if (stored == null || !stored.isEqual(sourceFetchedAt)) {
            persistenceError("업종 관계 원문 또는 수집 시각이 일치하지 않습니다. sourcePayloadId=$sourcePayloadId")
        }
    }

    /** 같은 source+payload PK의 저장 이력을 잠가 원문별 재호출 검산에 사용한다. */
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

    /** 변경 불가 singleton은 수정 없이 잠금만 획득한다. 모든 관계 쓰기의 첫 잠금이다. */
    private fun lockPreMarkerPayloadIdCutoff(): Long {
        val row =
            dsl
                .select(INDUSTRY_INCLUSION_RELATION_SYNC_STATE.PRE_MARKER_PAYLOAD_ID_CUTOFF)
                .from(INDUSTRY_INCLUSION_RELATION_SYNC_STATE)
                .where(INDUSTRY_INCLUSION_RELATION_SYNC_STATE.SINGLETON_ID.eq(SYNC_STATE_SINGLETON_ID))
                .forUpdate()
                .fetchOne()
                ?: persistenceError("업종 관계 sync state를 찾을 수 없습니다.")

        return row[INDUSTRY_INCLUSION_RELATION_SYNC_STATE.PRE_MARKER_PAYLOAD_ID_CUTOFF]
            ?: persistenceError("업종 관계 sync state의 payload cutoff가 없습니다.")
    }

    /** 대상 source의 이력과 수집 시각을 함께 읽되 원문 행을 쓰기 잠금에 포함하지 않는다. */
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
                    INDUSTRY_SOURCE_PAYLOADS.FETCHED_AT,
                ).from(INDUSTRY_INCLUSION_RELATIONS)
                .join(INDUSTRY_SOURCE_PAYLOADS)
                .on(INDUSTRY_SOURCE_PAYLOADS.ID.eq(INDUSTRY_INCLUSION_RELATIONS.SOURCE_PAYLOAD_ID))
                .where(INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID.`in`(sourceIndustryIds))
                .orderBy(INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID.asc(), INDUSTRY_INCLUSION_RELATIONS.ID.asc())
                .forUpdate()
                .of(INDUSTRY_INCLUSION_RELATIONS)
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
                    fetchedAt = row[INDUSTRY_SOURCE_PAYLOADS.FETCHED_AT] ?: persistenceError("관계 원문 수집 시각이 없습니다."),
                )
        }
        return relations
    }

    /** 기존 표시값·원문 FK는 그대로 두고 채택 종료 시각만 기록한다. */
    private fun ExistingRelationRow.toDeactivateQuery(synchronizedAt: OffsetDateTime): Query =
        dsl
            .update(INDUSTRY_INCLUSION_RELATIONS)
            .set(INDUSTRY_INCLUSION_RELATIONS.DELETED_AT, synchronizedAt)
            .set(INDUSTRY_INCLUSION_RELATIONS.UPDATED_AT, synchronizedAt)
            .where(INDUSTRY_INCLUSION_RELATIONS.ID.eq(id))
            .and(INDUSTRY_INCLUSION_RELATIONS.DELETED_AT.isNull)

    /** deletedAt이 있으면 늦게 도착해 처음부터 채택되지 않은 관측이다. */
    private fun IndustryInclusionRelationSaveCommand.toInsertQuery(
        sourceIndustryId: Long,
        sourcePayloadId: Long,
        synchronizedAt: OffsetDateTime,
        deletedAt: OffsetDateTime?,
    ): Query =
        dsl
            .insertInto(INDUSTRY_INCLUSION_RELATIONS)
            .set(INDUSTRY_INCLUSION_RELATIONS.DELETED_AT, deletedAt)
            .set(INDUSTRY_INCLUSION_RELATIONS.SOURCE_INDUSTRY_ID, sourceIndustryId)
            .set(INDUSTRY_INCLUSION_RELATIONS.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO, sequenceNo)
            .set(INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_CODE, includedIndustryCode)
            .set(INDUSTRY_INCLUSION_RELATIONS.INCLUDED_INDUSTRY_NAME, includedIndustryName)
            .set(INDUSTRY_INCLUSION_RELATIONS.CREATED_AT, synchronizedAt)
            .set(INDUSTRY_INCLUSION_RELATIONS.UPDATED_AT, synchronizedAt)

    /** 활성 여부와 무관한 이번 원문의 관측 수를 기록한다. 기존 marker는 수정하지 않는다. */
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

    /** 영향 행 수가 다르면 전체 transaction을 실패시켜 부분 저장을 막는다. */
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
        val fetchedAt: OffsetDateTime,
    ) {
        val observation = Observation(sourcePayloadId, fetchedAt, includedIndustryName)
        val value: RelationValue = RelationValue(sequenceNo, includedIndustryCode, includedIndustryName)
    }
}
