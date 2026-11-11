package kr.co.mate.mate_api.adapter.out.persistence.deployment

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.adapter.input.cli.deployment.CutoverProbeCommand
import kr.co.mate.mate_api.adapter.out.deployment.CutoverDatabaseCredentials
import kr.co.mate.mate_api.adapter.out.deployment.CutoverProbeRuntimeCredentials
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeError
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeFailure
import kr.co.mate.mate_api.application.service.deployment.CutoverProbeService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import software.amazon.awssdk.services.ssm.model.GetParametersResponse
import software.amazon.awssdk.services.ssm.model.Parameter
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.UUID

class CutoverProbeMigrationTest {
    private val server = SharedPostgresTestServers.migration
    private val postgres get() = server.container
    private val jdbc get() = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
    private val credentials get() = CutoverDatabaseCredentials(postgres.jdbcUrl, postgres.username, postgres.password)

    private fun adapter() = CutoverProbePersistenceAdapter(credentials = { credentials })

    @Test
    fun syntheticSdkAndRealSnapshotReturnSafeAndBusyForBothApprovedPairsWithoutChangingHistory() {
        assertThat(PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V*__*.sql").map { it.filename })
            .contains("V130_1__bid_notice_contract_method_detail_provenance.sql")
        for (version in listOf(128, 129)) {
            server.resetMigrationDatabase(version)
            assertThat(runCommand(version).stdout).contains("\"status\":\"safe\"", "\"incompatible_nonterminal\":0")
            fixture("RECEIVED", "industry-master-v2")
            val before = databaseEvidence()
            val response = runCommand(version)
            assertThat(response.exitCode).isZero()
            assertThat(response.stderr).isEmpty()
            assertThat(response.stdout).isEqualTo(
                "{\"schema\":1,\"from_writer_epoch\":${version - 128},\"to_writer_epoch\":1,\"status\":\"busy\",\"incompatible_nonterminal\":1}\n",
            )
            assertThat(databaseEvidence()).isEqualTo(before)
        }
    }

    @Test
    fun globalCountIncludesEveryNonterminalParserAndIgnoresCurrentRunDeletionRetryAndAttemptFilters() {
        server.resetMigrationDatabase(129)
        var expected = 0L
        for (parser in listOf("legacy-unversioned", "industry-master-v2")) {
            for (status in listOf("RECEIVED", "PROCESSING", "RETRY_WAIT")) {
                fixture(status, parser, deleted = true, outsideCurrent = true)
                expected++
                assertThat(adapter().countIncompatibleNonterminal(129)).isEqualTo(expected)
            }
        }
        for (status in listOf("PROCESSED", "PARTIALLY_PROCESSED", "FAILED")) fixture(status, "legacy-unversioned")
        for (status in listOf("RECEIVED", "PROCESSING", "RETRY_WAIT")) fixture(status, "industry-master-v3")
        jdbc.update(
            "INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status) VALUES ('PARTICIPATION_REGION','unrelated','RECEIVED')",
        )
        assertThat(adapter().countIncompatibleNonterminal(129)).isEqualTo(expected)
    }

    @Test
    fun unknownParserOriginStatusAndDisconnectedHistoryFailClosed() {
        val corruptions =
            listOf(
                "ALTER TABLE industry_source_payload_job_links DROP CONSTRAINT chk_industry_link_parser; UPDATE industry_source_payload_job_links SET parser_contract_version='future'",
                "ALTER TABLE nara_source_payload_processing_jobs DROP CONSTRAINT chk_nara_source_payload_jobs_status; UPDATE nara_source_payload_processing_jobs SET status='UNKNOWN'",
                "DELETE FROM industry_source_payload_job_links",
                "DELETE FROM industry_source_payloads",
                "UPDATE nara_source_payload_processing_jobs SET payload_type='PARTICIPATION_REGION'",
                "UPDATE industry_source_payloads SET current_processing_job_id=999999",
                "UPDATE industry_source_payload_job_links SET prior_processing_job_id=999999,origin='REPROCESS',reprocess_key=gen_random_uuid()",
            )
        corruptions.forEach { sql ->
            server.resetMigrationDatabase(129)
            fixture("RECEIVED", "industry-master-v2")
            fixtureConnection { it.createStatement().use { statement -> statement.execute(sql) } }
            assertFailure(CutoverProbeError.CUTOVER_PROBE_INCONSISTENT_HISTORY) { adapter().countIncompatibleNonterminal(129) }
        }
    }

    @Test
    fun unsupportedMigrationHistoryAndPairMismatchAreRejected() {
        server.resetMigrationDatabase(127)
        assertFailure(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED) { adapter().countIncompatibleNonterminal(128) }
        for (sql in listOf(
            "DELETE FROM flyway_schema_history WHERE version='20'",
            "UPDATE flyway_schema_history SET success=false WHERE version='20'",
            "UPDATE flyway_schema_history SET type='BASELINE' WHERE version='20'",
            "UPDATE flyway_schema_history SET version='130' WHERE version='129'",
            "UPDATE flyway_schema_history SET script='V20__wrong.sql' WHERE version='20'",
        )) {
            server.resetMigrationDatabase(129)
            jdbc.execute(sql)
            assertFailure(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED) { adapter().countIncompatibleNonterminal(129) }
        }
        server.resetMigrationDatabase(128)
        assertFailure(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED) { adapter().countIncompatibleNonterminal(129) }
        server.resetMigrationDatabase(129)
        assertFailure(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED) { adapter().countIncompatibleNonterminal(128) }
    }

    @ParameterizedTest
    @ValueSource(ints = [128, 129])
    fun knownFutureHistoryIsAcceptedWithoutChangingDatabase(version: Int) {
        server.resetMigrationDatabase(version)
        jdbc.update(
            """
            INSERT INTO flyway_schema_history
                (installed_rank,version,description,type,script,installed_by,execution_time,success)
            SELECT COALESCE(MAX(installed_rank),0)+1,'130.1','synthetic future','SQL',?,'synthetic',0,true
            FROM flyway_schema_history
            """.trimIndent(),
            "V130_1__bid_notice_contract_method_detail_provenance.sql",
        )
        val before = databaseEvidence()
        assertThat(adapter().countIncompatibleNonterminal(version)).isZero()
        assertThat(databaseEvidence()).isEqualTo(before)
    }

    @Test
    fun migrated134PassesBoundary129WithoutChangingDatabase() {
        server.resetMigrationDatabase(134)
        val before = databaseEvidence()
        assertThat(adapter().countIncompatibleNonterminal(129)).isZero()
        assertThat(databaseEvidence()).isEqualTo(before)
    }

    @ParameterizedTest
    @ValueSource(strings = ["version='999'", "version='130.10'", "script='V130__wrong.sql'", "type='JDBC'", "success=false"])
    fun unknownOrInvalidFutureHistoryIsRejectedWithoutChangingDatabase(assignment: String) {
        server.resetMigrationDatabase(134)
        jdbc.update("UPDATE flyway_schema_history SET $assignment WHERE version='130'")
        val before = databaseEvidence()
        assertFailure(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED) { adapter().countIncompatibleNonterminal(129) }
        assertThat(databaseEvidence()).isEqualTo(before)
    }

    @Test
    fun rawHistoryVersionAliasIsRejectedWithoutNormalizingOrChangingDatabase() {
        server.resetMigrationDatabase(129)
        jdbc.update("UPDATE flyway_schema_history SET version='129.0' WHERE version='129'")
        val before = databaseEvidence()
        assertFailure(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED) { adapter().countIncompatibleNonterminal(129) }
        assertThat(databaseEvidence()).isEqualTo(before)
    }

    @Test
    fun missingColumnsViewsWrongTypesAndRowSecurityAreNotMistakenForEmptyTables() {
        val mutations =
            listOf(
                "ALTER TABLE industry_master_sync_runs DROP COLUMN accepted_relation_pair_count CASCADE",
                "ALTER TABLE industry_source_payload_item_failures ALTER COLUMN validation_revision TYPE numeric",
                "ALTER TABLE industry_source_payload_item_failures RENAME TO saved_failures; CREATE VIEW industry_source_payload_item_failures AS SELECT * FROM saved_failures",
                "ALTER TABLE nara_source_payload_processing_jobs ENABLE ROW LEVEL SECURITY",
                "ALTER TABLE nara_source_payload_processing_jobs ALTER COLUMN status DROP NOT NULL",
            )
        mutations.forEach { sql ->
            server.resetMigrationDatabase(129)
            jdbc.execute(sql)
            assertFailure(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED) { adapter().countIncompatibleNonterminal(129) }
        }
    }

    @Test
    fun writerRoleCannotInsertUpdateDeleteOrCreateUsingTheProductionConnectionFactory() {
        server.resetMigrationDatabase(129)
        for (sql in listOf(
            "INSERT INTO industry_source_payload_item_failures DEFAULT VALUES",
            "UPDATE industry_source_payload_item_failures SET item_index=1",
            "DELETE FROM industry_source_payload_item_failures",
            "CREATE TABLE cutover_forbidden(id int)",
        )) {
            CutoverProbeConnections.open(credentials).use { connection ->
                assertThat(connection.isReadOnly).isTrue()
                assertThat(connection.transactionIsolation).isEqualTo(Connection.TRANSACTION_REPEATABLE_READ)
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery(
                            "SELECT current_setting('transaction_read_only'),current_setting('statement_timeout'),current_setting('lock_timeout'),current_setting('idle_in_transaction_session_timeout')",
                        ).use { row ->
                            row.next()
                            assertThat((1..4).map { row.getString(it) }).containsExactly("on", "5s", "1s", "10s")
                        }
                    assertThatThrownBy { statement.execute(sql) }.isInstanceOfSatisfying(SQLException::class.java) {
                        assertThat(it.sqlState).isEqualTo("25006")
                    }
                }
                connection.rollback()
            }
        }
    }

    @Test
    fun tableLockTimesOutWithoutClaimingSafe() {
        server.resetMigrationDatabase(129)
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { blocker ->
            blocker.autoCommit = false
            blocker.createStatement().use { it.execute("LOCK TABLE nara_source_payload_processing_jobs IN ACCESS EXCLUSIVE MODE") }
            try {
                assertFailure(CutoverProbeError.CUTOVER_PROBE_TIMEOUT) { adapter().countIncompatibleNonterminal(129) }
            } finally {
                blocker.rollback()
            }
        }
    }

    @Test
    fun oneSnapshotDoesNotMixCatalogAndConcurrentJobChanges() {
        server.resetMigrationDatabase(129)
        val snapshot =
            CutoverProbePersistenceAdapter(credentials = { credentials }, connect = {
                CutoverProbeConnections.open(it).also { connection ->
                    connection.createStatement().use { query ->
                        query.executeQuery("SELECT count(*) FROM public.nara_source_payload_processing_jobs").use { rows ->
                            rows.next()
                        }
                    }
                    fixture("RECEIVED", "industry-master-v2")
                }
            })
        assertThat(snapshot.countIncompatibleNonterminal(129)).isZero()
        assertThat(adapter().countIncompatibleNonterminal(129)).isEqualTo(1)
    }

    @Test
    fun executedProbeStatementsAreOnlyFixedSelectsAndTheConnectionIsClosed() {
        server.resetMigrationDatabase(129)
        val queries = mutableListOf<String>()
        lateinit var physical: Connection
        val probe =
            CutoverProbePersistenceAdapter(credentials = { credentials }, connect = {
                physical = CutoverProbeConnections.open(it)
                Proxy.newProxyInstance(Connection::class.java.classLoader, arrayOf(Connection::class.java)) { _, method, args ->
                    check(method.name != "commit")
                    if (method.name == "prepareStatement") queries.add(args!![0] as String)
                    method.invoke(physical, *(args ?: emptyArray()))
                } as Connection
            })
        assertThat(probe.countIncompatibleNonterminal(129)).isZero()
        assertThat(physical.isClosed).isTrue()
        assertThat(queries).hasSize(3)
        queries.forEach { sql ->
            assertThat(sql.trimStart()).matches("(?s)SELECT\\s+.*")
            assertThat(sql.lowercase()).doesNotContain("for update", "payload_json", "error_message")
        }
    }

    @Test
    fun jobsInDifferentRunsRemainInTheGlobalCount() {
        server.resetMigrationDatabase(129)
        repeat(2) {
            fixture("RECEIVED", "industry-master-v2")
            fixtureConnection { connection ->
                connection.createStatement().use { statement ->
                    statement.execute(
                        """INSERT INTO industry_master_sync_runs(producer_run_key,scope,first_page_no,num_of_rows,source,
                            operation,request_params,total_count,expected_page_count,created_at,updated_at)
                            VALUES (gen_random_uuid()::text,'FULL',1,1,'NARA','getIndstrytyBaseLawrgltInfoList',
                            '{"type":"json"}',1,1,now(),now())""",
                    )
                    statement.execute(
                        """UPDATE industry_source_payloads SET sync_run_id=(SELECT max(id) FROM industry_master_sync_runs),
                            page_no=1,content_hash=repeat('a',64) WHERE id=(SELECT max(id) FROM industry_source_payloads)""",
                    )
                }
            }
        }
        assertThat(adapter().countIncompatibleNonterminal(129)).isEqualTo(2)
    }

    @Test
    fun connectionFailureHasNoOriginalMessageOrCause() {
        server.resetMigrationDatabase(129)
        val snapshot =
            CutoverProbePersistenceAdapter(credentials = { credentials }, connect = { throw SQLException("jdbc-password-canary") })
        assertFailure(CutoverProbeError.CUTOVER_PROBE_DATABASE_UNAVAILABLE) { snapshot.countIncompatibleNonterminal(129) }
    }

    @Test
    fun countIncompatibleNonterminal_v128_countsAllLegacyAndV2NonterminalStates() {
        server.resetMigrationDatabase(128)
        var expected = 0L
        for (parser in listOf("legacy-unversioned", "industry-master-v2")) {
            for (status in listOf("RECEIVED", "PROCESSING", "RETRY_WAIT")) {
                fixture(status, parser, deleted = true)
                expected++
                assertThat(adapter().countIncompatibleNonterminal(128)).isEqualTo(expected)
            }
        }
        fixtureConnection { connection ->
            connection.createStatement().use {
                it.execute(
                    "UPDATE nara_source_payload_processing_jobs SET processing_started_at=now()-interval '1 day' WHERE status='PROCESSING'",
                )
            }
        }
        assertThat(adapter().countIncompatibleNonterminal(128)).isEqualTo(expected)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "UPDATE industry_source_payload_job_links SET origin='UNKNOWN'",
            "UPDATE industry_source_payload_job_links SET origin='LEGACY'",
            "DELETE FROM nara_source_payload_processing_jobs",
            "UPDATE industry_source_payloads SET current_processing_job_id=(SELECT max(processing_job_id) FROM industry_source_payload_job_links)",
            "UPDATE industry_source_payloads SET published_processing_job_id=(SELECT max(processing_job_id) FROM industry_source_payload_job_links)",
            "UPDATE industry_source_payloads SET sync_run_id=999999",
            "UPDATE industry_source_payload_job_links SET origin='REPROCESS',prior_processing_job_id=processing_job_id,reprocess_key=gen_random_uuid()",
            "UPDATE industry_source_payload_job_links SET origin='REPROCESS',prior_processing_job_id=(SELECT max(processing_job_id) FROM industry_source_payload_job_links),reprocess_key=gen_random_uuid() WHERE processing_job_id=(SELECT min(processing_job_id) FROM industry_source_payload_job_links)",
        ],
    )
    fun countIncompatibleNonterminal_corruptOwnership_rejectsInsteadOfIgnoringRows(sql: String) {
        server.resetMigrationDatabase(129)
        fixture("RECEIVED", "industry-master-v2")
        fixture("RECEIVED", "industry-master-v2")
        fixtureConnection { connection ->
            connection.createStatement().use { statement ->
                // 도달 불가능한 손상도 검사하기 위해 이 격리 fixture의 CHECK만 제거한다.
                statement.execute(
                    """DO ${'$'}${'$'} DECLARE c record; BEGIN
                    FOR c IN SELECT conrelid::regclass AS table_name,conname FROM pg_constraint
                    WHERE conrelid IN ('industry_source_payload_job_links'::regclass,'industry_source_payloads'::regclass) AND contype='c'
                    LOOP EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I',c.table_name,c.conname);
                    END LOOP; END ${'$'}${'$'}""",
                )
                statement.execute(sql)
            }
        }
        assertFailure(CutoverProbeError.CUTOVER_PROBE_INCONSISTENT_HISTORY) { adapter().countIncompatibleNonterminal(129) }
    }

    @Test
    fun countIncompatibleNonterminal_v3ParserOnV128_rejectsUnknownContract() {
        server.resetMigrationDatabase(129)
        fixture("RECEIVED", "industry-master-v3")
        // 신규 marker와 history만 과거처럼 위장하고 v3 Job은 남긴 손상 fixture다.
        jdbc.execute("ALTER TABLE industry_master_sync_runs DROP COLUMN accepted_relation_pair_count CASCADE")
        jdbc.execute("ALTER TABLE industry_source_payload_item_failures DROP COLUMN validation_revision CASCADE")
        jdbc.update("DELETE FROM flyway_schema_history WHERE version='129'")
        assertFailure(CutoverProbeError.CUTOVER_PROBE_INCONSISTENT_HISTORY) { adapter().countIncompatibleNonterminal(128) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["version=NULL", "version='20'", "type='JDBC'"])
    fun countIncompatibleNonterminal_invalidMigrationIdentity_rejectsSchema(assignment: String) {
        server.resetMigrationDatabase(129)
        jdbc.update("UPDATE flyway_schema_history SET $assignment WHERE version='129'")
        assertFailure(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED) { adapter().countIncompatibleNonterminal(129) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["57014", "55P03", "42501", "08006"])
    fun countIncompatibleNonterminal_queryFailure_rollsBackClosesAndHidesCause(sqlState: String) {
        server.resetMigrationDatabase(129)
        lateinit var physical: Connection
        var rollbacks = 0
        val probe =
            CutoverProbePersistenceAdapter(credentials = { credentials }, connect = {
                physical = CutoverProbeConnections.open(it)
                Proxy.newProxyInstance(Connection::class.java.classLoader, arrayOf(Connection::class.java)) { _, method, args ->
                    if (method.name == "prepareStatement") throw SQLException("canary-secret-query", sqlState)
                    if (method.name == "rollback") rollbacks++
                    check(method.name != "commit")
                    method.invoke(physical, *(args ?: emptyArray()))
                } as Connection
            })
        val code =
            if (sqlState in setOf("57014", "55P03")) {
                CutoverProbeError.CUTOVER_PROBE_TIMEOUT
            } else {
                CutoverProbeError.CUTOVER_PROBE_DATABASE_UNAVAILABLE
            }
        assertFailure(code) { probe.countIncompatibleNonterminal(129) }
        assertThat(rollbacks).isEqualTo(1)
        assertThat(physical.isClosed).isTrue()
    }

    @Test
    fun probe_populatedTerminalFailureAndRunEvidence_preservesEveryRow() {
        server.resetMigrationDatabase(129)
        fixture("FAILED", "legacy-unversioned")
        fixtureConnection { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """INSERT INTO industry_source_payload_item_failures
                    (source_payload_id,processing_job_id,item_index,scope,error_code,error_field,created_at)
                    SELECT source_payload_id,processing_job_id,0,'ITEM','SYNTHETIC_FAILURE','synthetic_field',now()
                    FROM industry_source_payload_job_links""",
                )
                statement.execute(
                    """INSERT INTO industry_master_sync_runs(producer_run_key,scope,first_page_no,num_of_rows,source,
                    operation,request_params,total_count,expected_page_count,created_at,updated_at)
                    VALUES ('preserved-run','FULL',1,1,'NARA','getIndstrytyBaseLawrgltInfoList','{"type":"json"}',1,1,now(),now())""",
                )
            }
        }
        val before = databaseEvidence()
        assertThat(before).allSatisfy { assertThat(it).isNotEmpty() }
        val result = runCommand(129)
        assertThat(result.exitCode).isZero()
        assertThat(result.stderr).isEmpty()
        assertThat(result.stdout).isEqualTo(
            "{\"schema\":1,\"from_writer_epoch\":1,\"to_writer_epoch\":1,\"status\":\"safe\",\"incompatible_nonterminal\":0}\n",
        )
        assertThat(databaseEvidence()).isEqualTo(before)
    }

    private fun runCommand(version: Int) =
        CutoverProbeCommand.execute(
            arrayOf("--mate-cutover-probe"),
            "{\"schema\":1,\"from_writer_epoch\":${version - 128},\"to_writer_epoch\":1}".byteInputStream(),
            { "{\"schema\":1,\"mode\":\"maintenance\",\"writer_epoch\":1}".toByteArray() },
        ) {
            // SDK만 합성한다. host/DB만 격리 fixture로 연결하며 production의 JDBC 연결/transaction 코드를 그대로 사용한다.
            val loader =
                CutoverProbeRuntimeCredentials { request ->
                    assertThat(request.names()).hasSize(3)
                    val values =
                        listOf(
                            "jdbc:postgresql://synthetic.invalid/mate_prod?sslmode=verify-full&sslrootcert=/run/rds-ca-bundle.pem",
                            "mate_prod_app",
                            "synthetic-secret",
                        )
                    GetParametersResponse
                        .builder()
                        .parameters(
                            request.names().zip(values).map { (name, value) ->
                                Parameter
                                    .builder()
                                    .name(name)
                                    .value(value)
                                    .build()
                            },
                        ).build()
                }
            CutoverProbeService(
                CutoverProbePersistenceAdapter(credentials = loader::load, connect = { CutoverProbeConnections.open(credentials) }),
            )
        }

    private fun assertFailure(
        code: CutoverProbeError,
        action: () -> Unit,
    ) {
        assertThatThrownBy { action() }.isInstanceOfSatisfying(CutoverProbeFailure::class.java) {
            assertThat(it.code).isEqualTo(code)
            assertThat(it.cause).isNull()
            assertThat(it.message).doesNotContain("canary", "jdbc:")
        }
    }

    private fun databaseEvidence(): List<List<Map<String, Any?>>> =
        listOf(
            "nara_source_payload_processing_jobs",
            "industry_source_payloads",
            "industry_source_payload_job_links",
            "industry_source_payload_item_failures",
            "industry_master_sync_runs",
            "flyway_schema_history",
        ).map { table -> jdbc.queryForList("SELECT * FROM $table ORDER BY 1") }

    // 이 테스트 전용 손상/과거 상태를 만들기 위해 격리 DB의 trigger만 우회한다. probe는 이 연결을 받지 않는다.
    private fun fixtureConnection(action: (Connection) -> Unit) {
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            connection.createStatement().use { it.execute("SET session_replication_role=replica") }
            action(connection)
        }
    }

    private fun fixture(
        status: String,
        parser: String,
        deleted: Boolean = false,
        outsideCurrent: Boolean = false,
    ) {
        fixtureConnection { connection ->
            connection.autoCommit = false

            fun insertJob(state: String): Long =
                connection
                    .prepareStatement(
                        """INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status,item_count,
                    succeeded_item_count,failed_item_count,processing_attempt_count,processing_token,processing_started_at,next_retry_at,deleted_at)
                    VALUES ('INDUSTRY_MASTER',?,?,1,?,?,99,
                      CASE WHEN ?='PROCESSING' THEN gen_random_uuid() END,
                      CASE WHEN ?='PROCESSING' THEN now() END,
                      CASE WHEN ?='RETRY_WAIT' THEN now()+interval '10 years' END,
                      CASE WHEN ? THEN now() END) RETURNING id""",
                    ).use { query ->
                        query.setString(1, UUID.randomUUID().toString())
                        query.setString(2, state)
                        query.setInt(3, if (state == "PROCESSED") 1 else 0)
                        query.setInt(4, if (state == "PARTIALLY_PROCESSED") 1 else 0)
                        query.setString(5, state)
                        query.setString(6, state)
                        query.setString(7, state)
                        query.setBoolean(8, deleted)
                        query.executeQuery().use { row ->
                            row.next()
                            row.getLong(1)
                        }
                    }
            val job = insertJob(status)
            val current = if (outsideCurrent) insertJob("RECEIVED") else job
            val raw =
                connection
                    .prepareStatement(
                        """INSERT INTO industry_source_payloads(source,operation,request_key,request_params,payload_json,fetched_at,item_count,current_processing_job_id)
                    VALUES ('NARA','getIndstrytyBaseLawrgltInfoList',?,'{}','{}',now(),1,?) RETURNING id""",
                    ).use { query ->
                        query.setString(1, UUID.randomUUID().toString())
                        query.setLong(2, current)
                        query.executeQuery().use { row ->
                            row.next()
                            row.getLong(1)
                        }
                    }
            connection
                .prepareStatement(
                    """INSERT INTO industry_source_payload_job_links(processing_job_id,source_payload_id,origin,parser_contract_version,created_at)
                    VALUES (?,?,?,?,now())""",
                ).use { query ->
                    query.setLong(1, job)
                    query.setLong(2, raw)
                    query.setString(
                        3,
                        if (parser ==
                            "legacy-unversioned"
                        ) {
                            "LEGACY"
                        } else {
                            "INITIAL"
                        },
                    )
                    query.setString(4, parser)
                    query.executeUpdate()
                }
            if (outsideCurrent) {
                connection
                    .prepareStatement(
                        """INSERT INTO industry_source_payload_job_links(processing_job_id,source_payload_id,origin,parser_contract_version,prior_processing_job_id,reprocess_key,created_at)
                    VALUES (?,?,'REPROCESS','industry-master-v3',?,gen_random_uuid(),now())""",
                    ).use { query ->
                        query.setLong(1, current)
                        query.setLong(2, raw)
                        query.setLong(3, job)
                        query.executeUpdate()
                    }
            }
            connection.commit()
        }
    }
}
