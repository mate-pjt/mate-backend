package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

@Testcontainers
class IndustryRelationPartialPublicationMigrationTest {
    private lateinit var jdbc: JdbcTemplate
    private lateinit var tx: TransactionTemplate

    @BeforeEach
    fun reset() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(128)
        val source = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(source)
        tx = TransactionTemplate(DataSourceTransactionManager(source))
    }

    @Test
    fun migration_preservesV2EvidenceAndAddsOnlyTwoNullableColumns() {
        val f = fixture()
        validation(f, "APPLIED", version = "industry-master-v2")
        val tables = tables()
        val columns = columns()
        val evidence =
            listOf(
                "industry_master_sync_runs",
                "industry_source_payloads",
                "industry_source_payload_job_links",
                "nara_source_payload_processing_jobs",
            )
        val before =
            evidence.associateWith {
                jdbc.queryForList("SELECT * FROM $it ORDER BY id".replace("job_links ORDER BY id", "job_links ORDER BY processing_job_id"))
            }
        migrate()
        assertThat(tables()).isEqualTo(tables)
        assertThat(columns() - columns.toSet()).containsExactlyInAnyOrder(
            "industry_master_sync_runs.accepted_relation_pair_count",
            "industry_source_payload_item_failures.validation_revision",
        )
        evidence.forEach { table ->
            val after = jdbc.queryForList("SELECT * FROM $table").map { row -> row.filterKeys { it != "accepted_relation_pair_count" } }
            assertThat(after).isEqualTo(before[table])
        }
        assertThat(jdbc.queryForObject("SELECT accepted_relation_pair_count FROM industry_master_sync_runs", Int::class.java)).isNull()
        assertThatThrownBy {
            jdbc.update("UPDATE industry_master_sync_runs SET updated_at=now() WHERE id=?", f.run)
        }.hasStackTraceContaining("immutable")
    }

    @Test
    fun migration_preservesV2BlockedOverfullPageAndWorkerFailures() {
        // V128은 원천 total=1과 실제 item=2의 불일치를 완료 때 BLOCKED로 기록할 수 있다.
        val f = fixture(overfullRelationFailures = true)
        validation(f, "BLOCKED", version = "industry-master-v2", deferred = 2)
        jdbc.update("UPDATE industry_master_sync_runs SET final_unresolved_item_count=2 WHERE id=?", f.run)
        val evidence =
            listOf(
                "industry_master_sync_runs",
                "industry_source_payloads",
                "industry_source_payload_job_links",
                "nara_source_payload_processing_jobs",
                "industry_source_payload_item_failures",
            )
        val before = evidence.associateWith { jdbc.queryForList("SELECT * FROM $it") }

        migrate()

        evidence.forEach { table ->
            val after =
                jdbc.queryForList("SELECT * FROM $table").map { row ->
                    row.filterKeys {
                        it != "accepted_relation_pair_count" &&
                            (table != "industry_source_payload_item_failures" || it != "validation_revision")
                    }
                }
            assertThat(after).containsExactlyInAnyOrderElementsOf(before.getValue(table))
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM industry_source_payload_item_failures", Int::class.java)).isEqualTo(2)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM industry_source_payload_item_failures WHERE validation_revision IS NOT NULL",
                Int::class.java,
            ),
        ).isZero()
        // 차단 이력의 보존이 부분 게시의 총수 상한 완화로 이어져서는 안 된다.
        assertThatThrownBy {
            jdbc.update(
                """UPDATE industry_master_sync_runs SET parser_contract_version='industry-master-v3',status='PARTIALLY_APPLIED',
                    final_unresolved_item_count=0,accepted_relation_pair_count=1,added_relation_count=0,updated_relation_count=0,
                    deactivated_relation_count=0,applied_at=now() WHERE id=?""",
                f.run,
            )
        }.hasStackTraceContaining("chk_industry_sync_pair_counts")
    }

    @Test
    fun finalFailures_requireSavedValidationInSameTransaction() {
        val f = fixture()
        migrate()
        assertThatThrownBy { tx.executeWithoutResult { failure(f) } }.hasStackTraceContaining("no saved validation")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM industry_source_payload_item_failures", Int::class.java)).isZero()
    }

    @Test
    fun v2Blocked_canUpgradeSameRevisionWithMultipleFieldFailuresAndCannotAppendLater() {
        val f = fixture()
        validation(f, "BLOCKED", version = "industry-master-v2", deferred = 1)
        migrate()
        tx.executeWithoutResult {
            failure(f, field = "source")
            failure(f, field = "included")
            save(f, "BLOCKED", deferred = 1, accepted = 0)
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM industry_source_payload_item_failures", Int::class.java)).isEqualTo(2)
        assertThat(
            jdbc.queryForObject("SELECT failed_item_count FROM nara_source_payload_processing_jobs WHERE id=?", Int::class.java, f.job),
        ).isZero()
        assertThatThrownBy { failure(f, field = "late") }.hasStackTraceContaining("invalid industry validation failure")
        assertThatThrownBy {
            jdbc.update("UPDATE industry_source_payload_item_failures SET error_field='changed'")
        }.hasStackTraceContaining("immutable")
        assertThatThrownBy { jdbc.update("DELETE FROM industry_source_payload_item_failures") }.hasStackTraceContaining("immutable")
        assertThatThrownBy {
            jdbc.update("UPDATE industry_master_sync_runs SET resolved_name_count=1 WHERE id=?", f.run)
        }.hasStackTraceContaining("immutable")
        assertThatThrownBy {
            jdbc.update("UPDATE industry_master_sync_runs SET parser_contract_version='industry-master-v2' WHERE id=?", f.run)
        }.hasStackTraceContaining("immutable")
    }

    @Test
    fun partialPublication_freezesRunSelectionAndUsesOneSuccessorChain() {
        val f = fixture()
        migrate()
        tx.executeWithoutResult {
            failure(f)
            save(f, "PARTIALLY_APPLIED", deferred = 1, accepted = 1)
            publish(f)
        }
        assertThatThrownBy {
            jdbc.update("UPDATE industry_master_sync_runs SET updated_at=now() WHERE id=?", f.run)
        }.hasStackTraceContaining("immutable")
        assertThatThrownBy { jdbc.update("DELETE FROM industry_master_sync_runs WHERE id=?", f.run) }.hasStackTraceContaining("immutable")
        assertThatThrownBy {
            jdbc.update("UPDATE industry_source_payloads SET published_processing_job_id=NULL WHERE id=?", f.raw)
        }.hasStackTraceContaining("immutable")
        assertThatThrownBy { failure(f, field = "late") }.hasStackTraceContaining("invalid industry validation failure")
        assertThatThrownBy {
            tx.executeWithoutResult {
                val next =
                    jdbc.queryForObject(
                        """INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status,page_no,item_count)
                        VALUES ('INDUSTRY_MASTER',gen_random_uuid()::text,'RECEIVED',1,2) RETURNING id""",
                        Long::class.java,
                    )!!
                jdbc.update(
                    """INSERT INTO industry_source_payload_job_links(processing_job_id,source_payload_id,prior_processing_job_id,origin,reprocess_key,parser_contract_version,created_at)
                        VALUES (?,?,?,'REPROCESS',gen_random_uuid(),'industry-master-v3',now())""",
                    next,
                    f.raw,
                    f.job,
                )
            }
        }.hasStackTraceContaining("published attempts are immutable")
        val child = fixture(previous = f.run)
        validation(child, "APPLIED", accepted = 0)
        val sibling = fixture(previous = f.run)
        assertThatThrownBy { validation(sibling, "APPLIED", accepted = 0) }.hasStackTraceContaining("uq_industry_applied_successor")
        assertThat(
            jdbc.queryForObject("SELECT previous_applied_run_id FROM industry_master_sync_runs WHERE id=?", Long::class.java, child.run),
        ).isEqualTo(f.run)
    }

    @Test
    fun partialPublication_requiresPositivePairsDeferredItemsAndNoAbsenceDeletion() {
        val f = fixture()
        migrate()
        listOf(Triple(0, 1, 0), Triple(1, 0, 0), Triple(1, 1, 1)).forEach { (accepted, deferred, deactivated) ->
            assertThatThrownBy {
                tx.executeWithoutResult {
                    failure(f)
                    save(f, "PARTIALLY_APPLIED", deferred = deferred, accepted = accepted, deactivated = deactivated)
                    publish(f)
                }
            }.hasStackTraceContaining("chk_industry_sync_partial")
        }
    }

    @Test
    fun finalEvidence_rejectsWrongRevisionScopeItemJobAndMissingSummaryCount() {
        val f = fixture()
        val other = fixture()
        migrate()
        rejected {
            tx.executeWithoutResult {
                failure(f, revision = 9)
                save(f, "BLOCKED", deferred = 1)
            }
        }
        rejected { failure(f, scope = "ITEM") }
        rejected { failure(f, item = 2) }
        rejected { failure(f.copy(job = other.job)) }
        assertThatThrownBy {
            tx.executeWithoutResult {
                failure(f)
                save(f, "BLOCKED", deferred = 0)
            }
        }.hasStackTraceContaining("summary mismatch")
        assertThatThrownBy { validation(f, "BLOCKED", deferred = 1) }.hasStackTraceContaining("summary mismatch")
    }

    @Test
    fun partialPublication_requiresPublishedCurrentTerminalPages() {
        val f = fixture()
        migrate()
        assertThatThrownBy {
            tx.executeWithoutResult {
                failure(f)
                save(f, "PARTIALLY_APPLIED", deferred = 1, accepted = 1)
            }
        }.hasStackTraceContaining("applied pages are incomplete")
        assertThat(
            jdbc.queryForObject("SELECT status FROM industry_master_sync_runs WHERE id=?", String::class.java, f.run),
        ).isEqualTo("INCOMPLETE")
    }

    private data class Fixture(
        val run: Long,
        val raw: Long,
        val job: Long,
    )

    private fun rejected(action: () -> Unit) {
        assertThatThrownBy(action).rootCause().isInstanceOfSatisfying(java.sql.SQLException::class.java) {
            assertThat(it.sqlState).isEqualTo("23514")
        }
    }

    private fun fixture(
        previous: Long? = null,
        overfullRelationFailures: Boolean = false,
    ): Fixture =
        tx.execute {
            val run =
                jdbc.queryForObject(
                    """INSERT INTO industry_master_sync_runs
                (producer_run_key,scope,first_page_no,num_of_rows,source,operation,request_params,previous_applied_run_id,total_count,expected_page_count,created_at,updated_at)
                VALUES (gen_random_uuid()::text,'FULL',1,2,'NARA','getIndstrytyBaseLawrgltInfoList','{"type":"json"}',?,?,1,now(),now()) RETURNING id""",
                    Long::class.java,
                    previous,
                    if (overfullRelationFailures) 1 else 2,
                )!!
            val job =
                jdbc.queryForObject(
                    """INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status,page_no,item_count,succeeded_item_count,processing_attempt_count,processed_at,
                    processing_token,processing_started_at)
                VALUES ('INDUSTRY_MASTER',gen_random_uuid()::text,?,1,2,?,1,CASE WHEN ? THEN NULL ELSE now() END,
                    CASE WHEN ? THEN gen_random_uuid() END,CASE WHEN ? THEN now() END) RETURNING id""",
                    Long::class.java,
                    if (overfullRelationFailures) "PROCESSING" else "PROCESSED",
                    if (overfullRelationFailures) 0 else 2,
                    overfullRelationFailures,
                    overfullRelationFailures,
                    overfullRelationFailures,
                )!!
            val raw =
                jdbc.queryForObject(
                    """INSERT INTO industry_source_payloads(source,operation,request_key,request_params,payload_json,fetched_at,item_count,current_processing_job_id,sync_run_id,page_no,content_hash)
                VALUES ('NARA','getIndstrytyBaseLawrgltInfoList',gen_random_uuid()::text,'{}','{"synthetic":true}',now(),2,?,?,1,repeat('a',64)) RETURNING id""",
                    Long::class.java,
                    job,
                    run,
                )!!
            jdbc.update(
                """INSERT INTO industry_source_payload_job_links(processing_job_id,source_payload_id,origin,parser_contract_version,saved_master_item_count,
                deferred_relation_item_count,inserted_master_count,updated_master_count,skipped_deleted_master_count,skipped_stale_master_count,created_at)
                VALUES (?,?,'INITIAL','industry-master-v2',?,?,?,0,0,?,now())""",
                job,
                raw,
                if (overfullRelationFailures) 2 else 0,
                if (overfullRelationFailures) 2 else 0,
                if (overfullRelationFailures) 2 else 0,
                if (overfullRelationFailures) 0 else 2,
            )
            if (overfullRelationFailures) {
                (0..1).forEach { item ->
                    jdbc.update(
                        """INSERT INTO industry_source_payload_item_failures(source_payload_id,processing_job_id,item_index,group_index,scope,error_code,error_field,created_at)
                            VALUES (?,?,?,1,'RELATION','MISSING_RELATION_NAME','includedIndustryName',now())""",
                        raw,
                        job,
                        item,
                    )
                }
                jdbc.update(
                    """UPDATE nara_source_payload_processing_jobs SET status='PARTIALLY_PROCESSED',failed_item_count=2,
                        processing_token=NULL,processing_started_at=NULL,processed_at=now() WHERE id=?""",
                    job,
                )
            }
            Fixture(run, raw, job)
        }!!

    private fun failure(
        f: Fixture,
        revision: Long = 8,
        item: Int = 0,
        field: String = "source",
        scope: String = "RELATION",
    ) = jdbc.update(
        """INSERT INTO industry_source_payload_item_failures(source_payload_id,processing_job_id,item_index,group_index,scope,error_code,error_field,validation_revision,created_at)
            VALUES (?,?,?,1,?,'MISSING_RELATION_NAME',?,?,now())""",
        f.raw,
        f.job,
        item,
        scope,
        field,
        revision,
    )

    private fun validation(
        f: Fixture,
        status: String,
        version: String = "industry-master-v3",
        deferred: Int = 0,
        accepted: Int? = null,
    ) {
        tx.executeWithoutResult {
            save(f, status, version, deferred, accepted)
            if (status == "APPLIED" || status == "PARTIALLY_APPLIED") publish(f)
        }
    }

    private fun save(
        f: Fixture,
        status: String,
        version: String = "industry-master-v3",
        deferred: Int = 0,
        accepted: Int? = null,
        deactivated: Int = 0,
    ) {
        val published = status != "BLOCKED"
        val pairAssignment = if (version == "industry-master-v3") ",accepted_relation_pair_count=${accepted ?: "NULL"}" else ""
        jdbc.update(
            """UPDATE industry_master_sync_runs SET status=?,validation_revision=8,parser_contract_version=?,manifest_digest=repeat('b',64),
                final_unresolved_item_count=0,final_deferred_relation_item_count=?,resolved_name_count=0,
                added_relation_count=?,updated_relation_count=?,deactivated_relation_count=?,validated_at=now(),
                applied_at=CASE WHEN ? THEN now() END $pairAssignment WHERE id=?""",
            status,
            version,
            deferred,
            if (published) 0 else null,
            if (published) 0 else null,
            if (published) deactivated else null,
            published,
            f.run,
        )
    }

    private fun publish(f: Fixture) =
        jdbc.update("UPDATE industry_source_payloads SET published_processing_job_id=current_processing_job_id WHERE id=?", f.raw)

    private fun tables() =
        jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema='public' ORDER BY table_name",
            String::class.java,
        )

    private fun columns() =
        jdbc.queryForList(
            "SELECT table_name||'.'||column_name FROM information_schema.columns WHERE table_schema='public' ORDER BY 1",
            String::class.java,
        )

    private fun migrate() {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("129"))
            .load()
            .migrate()
    }

    private companion object {
        @Container @JvmStatic
        val postgres: PostgreSQLContainer = SharedPostgresTestServers.migration.container
    }
}
