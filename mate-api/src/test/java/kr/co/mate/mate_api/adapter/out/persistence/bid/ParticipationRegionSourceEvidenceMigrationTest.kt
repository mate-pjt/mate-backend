package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers
class ParticipationRegionSourceEvidenceMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(117)
        val postgres = server.container
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
    }

    @Test
    fun `V118은 기존 지역과 publication을 보존하고 새로운 source 집합만 격리한다`() {
        val noticeId =
            id(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES ('REG-EVIDENCE','00','test','CONSTRUCTION','NORMAL') RETURNING id",
            )
        val runId =
            id(
                "INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end) VALUES ('evidence','INCREMENTAL',now(),now()) RETURNING id",
            )
        val sourceId = source("legacy")
        jdbc.update(
            "INSERT INTO bid_notice_participation_regions(bid_notice_id,source_payload_id,raw_region_name,mapping_status) VALUES (?,?,'서울특별시','UNMATCHED')",
            noticeId,
            sourceId,
        )
        jdbc.update(
            "INSERT INTO bid_notice_participation_region_publications(bid_notice_id,outcome,collection_run_id,published_at) VALUES (?,'HAS_ROWS',?,now())",
            noticeId,
            runId,
        )
        jdbc.update(
            "INSERT INTO bid_notice_participation_region_current_items(bid_notice_id,source_payload_id,raw_region_name,mapping_status,display_order) VALUES (?,?,'서울특별시','UNMATCHED',1)",
            noticeId,
            sourceId,
        )
        val before = legacyRows()
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("118"))
            .load()
            .migrate()
        assertThat(legacyRows()).isEqualTo(before)
        assertThat(id("SELECT count(*) FROM bid_notice_participation_region_source_receipts")).isZero()
        assertThat(id("SELECT count(*) FROM bid_notice_participation_region_source_items")).isZero()

        val secondSourceId = source("new")
        receipt(sourceId)
        receipt(secondSourceId)
        evidenceItem(sourceId, noticeId)
        evidenceItem(secondSourceId, noticeId)
        assertThat(id("SELECT count(*) FROM bid_notice_participation_region_source_items")).isEqualTo(2)
        assertThatThrownBy { evidenceItem(sourceId, noticeId) }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { receipt(-1) }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { evidenceItem(-1, noticeId) }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { evidenceItem(sourceId, -1) }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE bid_notice_participation_region_source_receipts SET failed_item_count=2 WHERE source_payload_id=?",
                sourceId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThat(legacyRows()).isEqualTo(before)
    }

    private fun source(key: String): Long {
        val job =
            jdbc.queryForObject(
                "INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status,item_count) VALUES ('PARTICIPATION_REGION',?,'RECEIVED',0) RETURNING id",
                Long::class.java,
                key,
            )!!
        return jdbc.queryForObject(
            """
            INSERT INTO bid_notice_participation_region_source_payloads(processing_job_id,source,operation,request_key,request_params,payload_json,fetched_at,item_count,request_scope,raw_bid_ntce_no,raw_bid_ntce_ord)
            VALUES (?,'NARA','getBidPblancListInfoPrtcptPsblRgn',?,'{}','{}',now(),1,'BID_NOTICE','REG-EVIDENCE','00') RETURNING id
            """.trimIndent(),
            Long::class.java,
            job,
            key,
        )!!
    }

    private fun receipt(sourceId: Long) {
        jdbc.update(
            "INSERT INTO bid_notice_participation_region_source_receipts(source_payload_id,item_count,succeeded_item_count,failed_item_count,result_digest,normalized_at) VALUES (?,1,1,0,?,now())",
            sourceId,
            "a".repeat(64),
        )
    }

    private fun evidenceItem(
        sourceId: Long,
        noticeId: Long,
    ) {
        jdbc.update(
            "INSERT INTO bid_notice_participation_region_source_items(source_payload_id,bid_notice_id,raw_region_name,mapping_status) VALUES (?,?,'서울특별시','UNMATCHED')",
            sourceId,
            noticeId,
        )
    }

    private fun legacyRows(): Map<String, List<Map<String, Any?>>> =
        listOf(
            "bid_notice_participation_regions",
            "bid_notice_participation_region_publications",
            "bid_notice_participation_region_current_items",
        ).associateWith { jdbc.queryForList("SELECT * FROM $it ORDER BY 1") }

    private fun id(sql: String): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java))
}
