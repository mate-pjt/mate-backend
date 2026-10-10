package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSyncCommand
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.OffsetDateTime
import java.util.UUID

@Testcontainers
class IndustryInclusionSyncVersionMigrationTest {
    private lateinit var dataSource: DriverManagerDataSource
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        SharedPostgresTestServers.migration.resetMigrationDatabase(58)
    }

    @Test
    @DisplayName("V59는 MAX payload id를 cutoff로 기록하고 기존 non-empty 관계를 payload별 marker로 backfill한다")
    fun v59_existingNonEmptyRelations_backfillsSyncVersionsByPayload() {
        val sourceIndustryId = insertIndustry("5246", "식품판매업")
        val historicalPayloadId = insertIndustrySourcePayload()
        val activePayloadId = insertIndustrySourcePayload()
        val historicalRelationIds =
            listOf(
                insertRelation(sourceIndustryId, historicalPayloadId, 1, "4013", "축산물판매업"),
                insertRelation(sourceIndustryId, historicalPayloadId, 2, "5211", "식품소분업"),
            )
        jdbcTemplate.update(
            "UPDATE industry_inclusion_relations SET deleted_at = CURRENT_TIMESTAMP WHERE id IN (?, ?)",
            historicalRelationIds[0],
            historicalRelationIds[1],
        )
        insertRelation(sourceIndustryId, activePayloadId, 1, "1399", "식품제조·가공업")
        val trailingEmptyPayloadId = insertIndustrySourcePayload()

        flyway().migrate()

        assertThat(findSyncState()).isEqualTo(SyncState(1, trailingEmptyPayloadId))
        assertThat(
            jdbcTemplate.query(
                """
                SELECT source_payload_id, relation_count
                FROM industry_inclusion_relation_sync_versions
                WHERE source_industry_id = ?
                ORDER BY source_payload_id
                """.trimIndent(),
                { row, _ ->
                    SyncVersionBackfill(
                        sourcePayloadId = row.getLong("source_payload_id"),
                        relationCount = row.getInt("relation_count"),
                    )
                },
                sourceIndustryId,
            ),
        ).containsExactly(
            SyncVersionBackfill(historicalPayloadId, 2),
            SyncVersionBackfill(activePayloadId, 1),
        )
    }

    @Test
    @DisplayName("V58 마지막 empty payload는 V59 cutoff와 같아도 replay가 C006이고 active 상태를 보존한다")
    fun v59_preMarkerEmptyReplay_returnsC006AndKeepsLaterActiveState() {
        val sourceIndustryId = insertIndustry("5246", "식품판매업")
        val nonEmptyPayloadId = insertIndustrySourcePayload()
        insertRelation(sourceIndustryId, nonEmptyPayloadId, 1, "4013", "축산물판매업")
        val emptyPayloadId = insertIndustrySourcePayload()

        assertThat(findPayloadStatus(emptyPayloadId)).isEqualTo("PROCESSED")
        assertThat(countRelationsForPayload(emptyPayloadId)).isZero()

        flyway().migrate()
        val beforeRelations = findRelationSnapshots(sourceIndustryId)
        val beforeMarkers = findSyncVersionSnapshots(sourceIndustryId)
        val beforeSyncState = findSyncState()

        assertThat(emptyPayloadId).isEqualTo(beforeSyncState.preMarkerPayloadIdCutoff)
        assertThat(beforeMarkers).containsExactly(SyncVersionBackfill(nonEmptyPayloadId, 1))

        assertThatThrownBy {
            synchronize(
                sourcePayloadId = emptyPayloadId,
                commands = listOf(IndustryInclusionRelationSyncCommand("5246", emptyList())),
                synchronizedAt = OffsetDateTime.parse("2026-07-06T00:00:00+09:00"),
            )
        }.isInstanceOfSatisfying(MateException::class.java) { exception ->
            assertThat(exception.errorCode.code).isEqualTo("C006")
        }

        assertThat(findActiveRelationCodes(sourceIndustryId)).containsExactly("4013")
        assertThat(findRelationSnapshots(sourceIndustryId)).containsExactlyElementsOf(beforeRelations)
        assertThat(findSyncVersionSnapshots(sourceIndustryId)).containsExactlyElementsOf(beforeMarkers)
        assertThat(findSyncState()).isEqualTo(beforeSyncState)
    }

    @Test
    @DisplayName("V58 마지막 non-empty payload는 V59 cutoff와 같아도 backfilled marker로 exact replay를 허용한다")
    fun v59_backfilledNonEmptyPayloadExactReplay_isIdempotentAtCutoff() {
        val sourceIndustryId = insertIndustry("5246", "식품판매업")
        val nonEmptyPayloadId = insertIndustrySourcePayload()
        insertRelation(sourceIndustryId, nonEmptyPayloadId, 1, "4013", "축산물판매업")
        flyway().migrate()
        val beforeRelations = findRelationSnapshots(sourceIndustryId)
        val beforeMarkers = findSyncVersionSnapshots(sourceIndustryId)

        assertThat(nonEmptyPayloadId).isEqualTo(findSyncState().preMarkerPayloadIdCutoff)

        val result =
            synchronize(
                sourcePayloadId = nonEmptyPayloadId,
                commands =
                    listOf(
                        IndustryInclusionRelationSyncCommand(
                            sourceIndustryCode = "5246",
                            relations = listOf(IndustryInclusionRelationSaveCommand(1, "4013", "축산물판매업")),
                        ),
                    ),
                synchronizedAt = OffsetDateTime.parse("2026-07-06T00:00:00+09:00"),
            )

        assertThat(result.synchronizedSourceCount).isOne()
        assertThat(result.activeRelationCount).isOne()
        assertThat(result.deactivatedRelationCount).isZero()
        assertThat(findRelationSnapshots(sourceIndustryId)).containsExactlyElementsOf(beforeRelations)
        assertThat(findSyncVersionSnapshots(sourceIndustryId)).containsExactlyElementsOf(beforeMarkers)
    }

    @Test
    @DisplayName("V59는 marker의 composite PK, non-negative count, source FK를 강제한다")
    fun v59_syncVersionConstraints_rejectInvalidMarkers() {
        val sourceIndustryId = insertIndustry("5246", "식품판매업")
        val sourcePayloadId = insertIndustrySourcePayload()
        val otherPayloadId = insertIndustrySourcePayload()
        flyway().migrate()

        insertSyncVersion(sourceIndustryId, sourcePayloadId, 0)

        assertThatThrownBy { insertSyncVersion(sourceIndustryId, sourcePayloadId, 0) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertSyncVersion(sourceIndustryId, otherPayloadId, -1) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertSyncVersion(Long.MAX_VALUE, otherPayloadId, 0) }
            .isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertSyncVersion(sourceIndustryId, Long.MAX_VALUE, 0) }
            .isInstanceOf(DataAccessException::class.java)

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT relation_count FROM industry_inclusion_relation_sync_versions",
                Int::class.java,
            ),
        ).isZero()
    }

    @Test
    @DisplayName("V59 sync state는 singleton id와 non-negative cutoff를 강제한다")
    fun v59_syncStateConstraints_enforceSingletonAndNonNegativeCutoff() {
        val cutoffPayloadId = insertIndustrySourcePayload()
        flyway().migrate()
        val expectedState = SyncState(1, cutoffPayloadId)
        val smallerValidCutoff = cutoffPayloadId - 1

        assertThat(findSyncState()).isEqualTo(expectedState)
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO industry_inclusion_relation_sync_state (singleton_id, pre_marker_payload_id_cutoff) VALUES (1, ?)",
                cutoffPayloadId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                "INSERT INTO industry_inclusion_relation_sync_state (singleton_id, pre_marker_payload_id_cutoff) VALUES (2, ?)",
                cutoffPayloadId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE industry_inclusion_relation_sync_state SET pre_marker_payload_id_cutoff = -1 WHERE singleton_id = 1",
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThat(smallerValidCutoff).isNotNegative()
        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE industry_inclusion_relation_sync_state SET pre_marker_payload_id_cutoff = ? WHERE singleton_id = 1",
                smallerValidCutoff,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update("DELETE FROM industry_inclusion_relation_sync_state WHERE singleton_id = 1")
        }.isInstanceOf(DataAccessException::class.java)

        assertThat(findSyncState()).isEqualTo(expectedState)
    }

    private fun synchronize(
        sourcePayloadId: Long,
        commands: List<IndustryInclusionRelationSyncCommand>,
        synchronizedAt: OffsetDateTime,
    ) = DSL.using(dataSource, SQLDialect.POSTGRES).transactionResult { configuration ->
        val dsl = DSL.using(configuration)
        val fetchedAt =
            jdbcTemplate.queryForObject(
                "SELECT fetched_at FROM industry_source_payloads WHERE id = ?",
                OffsetDateTime::class.java,
                sourcePayloadId,
            )!!
        IndustryInclusionRelationPersistenceAdapter(dsl).synchronize(sourcePayloadId, fetchedAt, commands, synchronizedAt)
    }

    private fun findSyncState(): SyncState =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                SELECT singleton_id, pre_marker_payload_id_cutoff
                FROM industry_inclusion_relation_sync_state
                """.trimIndent(),
                { row, _ -> SyncState(row.getInt("singleton_id"), row.getLong("pre_marker_payload_id_cutoff")) },
            ),
        )

    private fun findSyncVersionSnapshots(sourceIndustryId: Long): List<SyncVersionBackfill> =
        jdbcTemplate.query(
            """
            SELECT source_payload_id, relation_count
            FROM industry_inclusion_relation_sync_versions
            WHERE source_industry_id = ?
            ORDER BY source_payload_id
            """.trimIndent(),
            { row, _ -> SyncVersionBackfill(row.getLong("source_payload_id"), row.getInt("relation_count")) },
            sourceIndustryId,
        )

    private fun findRelationSnapshots(sourceIndustryId: Long): List<Map<String, Any?>> =
        jdbcTemplate.queryForList(
            """
            SELECT id, source_payload_id, sequence_no, included_industry_code, included_industry_name, deleted_at
            FROM industry_inclusion_relations
            WHERE source_industry_id = ?
            ORDER BY id
            """.trimIndent(),
            sourceIndustryId,
        )

    private fun findActiveRelationCodes(sourceIndustryId: Long): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT included_industry_code
            FROM industry_inclusion_relations
            WHERE source_industry_id = ? AND deleted_at IS NULL
            ORDER BY sequence_no, included_industry_code
            """.trimIndent(),
            String::class.java,
            sourceIndustryId,
        )

    private fun findPayloadStatus(sourcePayloadId: Long): String? =
        jdbcTemplate.queryForObject(
            "SELECT status FROM industry_source_payloads WHERE id = ?",
            String::class.java,
            sourcePayloadId,
        )

    private fun countRelationsForPayload(sourcePayloadId: Long): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM industry_inclusion_relations WHERE source_payload_id = ?",
            Int::class.java,
            sourcePayloadId,
        ) ?: 0

    private fun insertSyncVersion(
        sourceIndustryId: Long,
        sourcePayloadId: Long,
        relationCount: Int,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO industry_inclusion_relation_sync_versions (
                source_industry_id, source_payload_id, relation_count
            ) VALUES (?, ?, ?)
            """.trimIndent(),
            sourceIndustryId,
            sourcePayloadId,
            relationCount,
        )
    }

    private fun insertRelation(
        sourceIndustryId: Long,
        sourcePayloadId: Long,
        sequenceNo: Int,
        includedCode: String,
        includedName: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO industry_inclusion_relations (
                    source_industry_id, source_payload_id, sequence_no,
                    included_industry_code, included_industry_name
                ) VALUES (?, ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                sourceIndustryId,
                sourcePayloadId,
                sequenceNo,
                includedCode,
                includedName,
            ),
        )

    private fun insertIndustry(
        code: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO industries (code, name, is_active) VALUES (?, ?, TRUE) RETURNING id",
                Long::class.java,
                code,
                name,
            ),
        )

    private fun insertIndustrySourcePayload(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO industry_source_payloads (
                    source, operation, request_key, request_params, payload_json, fetched_at, status
                ) VALUES ('NARA', 'getIndstrytyBaseLawrgltInfoList', ?, '{}'::jsonb, '{}'::jsonb,
                          CURRENT_TIMESTAMP, 'PROCESSED')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "v59-industry-${UUID.randomUUID()}",
            ),
        )

    private fun flyway(target: String? = "59"): Flyway {
        val configuration =
            Flyway
                .configure()
                .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
                .locations(MIGRATION_LOCATION)
                .cleanDisabled(false)
        if (target != null) configuration.target(MigrationVersion.fromVersion(target))
        return configuration.load()
    }

    private data class SyncVersionBackfill(
        val sourcePayloadId: Long,
        val relationCount: Int,
    )

    private data class SyncState(
        val singletonId: Int,
        val preMarkerPayloadIdCutoff: Long,
    )

    private companion object {
        private const val MIGRATION_LOCATION = "classpath:db/migration"

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}
