package kr.co.mate.mate_api.adapter.out.persistence.deployment

import kr.co.mate.mate_api.adapter.out.deployment.CutoverDatabaseCredentials
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeError
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeFailure
import kr.co.mate.mate_api.application.port.out.deployment.CutoverProbeSnapshotPort
import org.flywaydb.core.api.MigrationVersion
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.Properties

/** V128/V129 양쪽을 읽으므로 최신 generated record 대신 고정 JDBC SELECT만 소유한다. */
internal class CutoverProbePersistenceAdapter(
    private val credentials: () -> CutoverDatabaseCredentials,
    private val connect: (CutoverDatabaseCredentials) -> Connection = CutoverProbeConnections::open,
) : CutoverProbeSnapshotPort {
    override fun countIncompatibleNonterminal(schemaVersion: Int): Long {
        if (schemaVersion !in 128..129) fail(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED)
        // 외부 identity 조회는 DB transaction 밖에서 끝낸다.
        val settings = credentials()
        try {
            return connect(settings).use { connection ->
                try {
                    // catalog와 집계가 같은 snapshot을 쓰며 어떤 종료 경로에서도 commit하지 않는다.
                    validateCatalog(connection, schemaVersion)
                    validateMigrations(connection, schemaVersion)
                    countJobs(connection, schemaVersion)
                } finally {
                    connection.rollback()
                }
            }
        } catch (failure: CutoverProbeFailure) {
            throw failure
        } catch (failure: SQLException) {
            fail(
                if (failure.sqlState in
                    setOf("57014", "55P03")
                ) {
                    CutoverProbeError.CUTOVER_PROBE_TIMEOUT
                } else {
                    CutoverProbeError.CUTOVER_PROBE_DATABASE_UNAVAILABLE
                },
            )
        } catch (_: Exception) {
            fail(CutoverProbeError.CUTOVER_PROBE_DATABASE_UNAVAILABLE)
        }
    }

    /** 실제 table·필수 컬럼의 내장 타입·nullability를 확인해 이름만 같은 view나 숨겨진 RLS 결과를 거절한다. */
    private fun validateCatalog(
        connection: Connection,
        version: Int,
    ) {
        val expected = requiredColumns(version)
        val actual = mutableMapOf<String, MutableMap<String, Pair<String, Boolean>>>()
        connection.prepareStatement(CATALOG_SQL).use { query ->
            query.queryTimeout = 5
            query.executeQuery().use { rows ->
                while (rows.next()) {
                    if (rows.getString("relkind") != "r" ||
                        rows.getBoolean("relrowsecurity") ||
                        rows.getString("type_schema") != "pg_catalog"
                    ) {
                        fail(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED)
                    }
                    actual.getOrPut(rows.getString("relname")) { mutableMapOf() }[rows.getString("attname")] =
                        rows.getString("typname") to rows.getBoolean("attnotnull")
                }
            }
        }
        if (expected.any { (table, columns) -> columns.any { (name, definition) -> actual[table]?.get(name) != definition } }) {
            fail(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED)
        }
        if (version == 128 &&
            (
                actual[RUNS]?.containsKey("accepted_relation_pair_count") == true ||
                    actual[FAILURES]?.containsKey("validation_revision") == true
            )
        ) {
            fail(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED)
        }
    }

    /** JAR의 실제 migration 파일 집합과 이력만 대조한다. Flyway 실행·checksum 수정·전체 과거 SQL 재검산은 하지 않는다. */
    private fun validateMigrations(
        connection: Connection,
        version: Int,
    ) {
        val catalog =
            CutoverProbeMigrationCatalog.create(
                PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V*__*.sql").map { it.filename },
                MigrationVersion.fromVersion(version.toString()),
            )
        // DB 이력은 별칭 정규화 없이 원문 그대로 읽어 필수 경계와 JAR 전체 파일에 각각 대조한다.
        val actual = mutableMapOf<String, String>()
        connection.prepareStatement("SELECT version,type,script,success FROM public.flyway_schema_history").use { query ->
            query.queryTimeout = 5
            query.executeQuery().use { rows ->
                while (rows.next()) {
                    val number = rows.getString("version") ?: fail(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED)
                    if (rows.getString("type") != "SQL" ||
                        !rows.getBoolean("success") ||
                        rows.wasNull() ||
                        actual.put(number, rows.getString("script")) != null
                    ) {
                        fail(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED)
                    }
                }
            }
        }
        if (catalog.required.any { (number, script) -> actual[number] != script } ||
            actual.any { (number, script) -> catalog.known[number] != script }
        ) {
            fail(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED)
        }
    }

    /** 집계는 모든 업종 Job을 대상으로 한다. 재시도 시각·삭제·run·현재 선택 여부는 실행 가능성의 제외 근거가 아니다. */
    private fun countJobs(
        connection: Connection,
        version: Int,
    ): Long =
        connection.prepareStatement(JOBS_SQL).use { query ->
            query.queryTimeout = 5
            query.setInt(1, version)
            query.setInt(2, version)
            query.setInt(3, version)
            query.executeQuery().use { rows ->
                if (!rows.next()) fail(CutoverProbeError.CUTOVER_PROBE_INCONSISTENT_HISTORY)
                val inconsistent = rows.getBoolean("inconsistent")
                if (rows.wasNull() || inconsistent) fail(CutoverProbeError.CUTOVER_PROBE_INCONSISTENT_HISTORY)
                val count =
                    try {
                        rows.getBigDecimal("incompatible_nonterminal")?.longValueExact()
                    } catch (_: ArithmeticException) {
                        null
                    } ?: fail(CutoverProbeError.CUTOVER_PROBE_INCONSISTENT_HISTORY)
                if (count < 0 || rows.next()) fail(CutoverProbeError.CUTOVER_PROBE_INCONSISTENT_HISTORY)
                count
            }
        }

    private companion object {
        const val JOBS = "nara_source_payload_processing_jobs"
        const val LINKS = "industry_source_payload_job_links"
        const val RAWS = "industry_source_payloads"
        const val RUNS = "industry_master_sync_runs"
        const val FAILURES = "industry_source_payload_item_failures"

        /** 조회에 사용하는 필수 컬럼만 선언하고 두 schema를 구별하는 신규 컬럼은 별도로 검산한다. */
        private fun requiredColumns(version: Int): Map<String, Map<String, Pair<String, Boolean>>> {
            val columns =
                mapOf(
                    "flyway_schema_history" to
                        mapOf(
                            "version" to ("varchar" to false),
                            "type" to ("varchar" to true),
                            "script" to ("varchar" to true),
                            "success" to ("bool" to true),
                        ),
                    JOBS to mapOf("id" to ("int8" to true), "payload_type" to ("varchar" to true), "status" to ("varchar" to true)),
                    LINKS to
                        mapOf(
                            "processing_job_id" to ("int8" to true),
                            "source_payload_id" to ("int8" to true),
                            "prior_processing_job_id" to ("int8" to false),
                            "origin" to ("varchar" to true),
                            "reprocess_key" to ("uuid" to false),
                            "parser_contract_version" to ("varchar" to true),
                            "saved_master_item_count" to ("int4" to false),
                        ),
                    RAWS to
                        mapOf(
                            "id" to ("int8" to true),
                            "current_processing_job_id" to ("int8" to true),
                            "published_processing_job_id" to ("int8" to false),
                            "sync_run_id" to ("int8" to false),
                        ),
                    RUNS to
                        mapOf("id" to ("int8" to true), "status" to ("varchar" to true), "parser_contract_version" to ("varchar" to false)),
                    FAILURES to mapOf("id" to ("int8" to true)),
                ).toMutableMap()
            if (version == 129) {
                columns[RUNS] = columns.getValue(RUNS) + ("accepted_relation_pair_count" to ("int4" to false))
                columns[FAILURES] = columns.getValue(FAILURES) + ("validation_revision" to ("int8" to false))
            }
            return columns
        }

        private fun fail(code: CutoverProbeError): Nothing = throw CutoverProbeFailure(code)

        val CATALOG_SQL =
            """
            SELECT c.relname,c.relkind,c.relrowsecurity,a.attname,t.typname,a.attnotnull,tn.nspname AS type_schema
            FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
            JOIN pg_catalog.pg_attribute a ON a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped
            JOIN pg_catalog.pg_type t ON t.oid=a.atttypid JOIN pg_catalog.pg_namespace tn ON tn.oid=t.typnamespace
            WHERE n.nspname='public' AND c.relname IN (
                'flyway_schema_history','nara_source_payload_processing_jobs','industry_source_payload_job_links',
                'industry_source_payloads','industry_master_sync_runs','industry_source_payload_item_failures')
            """.trimIndent()

        // 판정에 필요한 enum·ID·귀속만 읽는다. 원문과 실패 상세는 projection에도 포함하지 않는다.
        val JOBS_SQL =
            """
            SELECT
              (SELECT count(DISTINCT j.id) FROM public.nara_source_payload_processing_jobs j
               JOIN public.industry_source_payload_job_links l ON l.processing_job_id=j.id
               WHERE j.payload_type='INDUSTRY_MASTER' AND j.status IN ('RECEIVED','PROCESSING','RETRY_WAIT')
                 AND l.parser_contract_version IN ('legacy-unversioned','industry-master-v2')) AS incompatible_nonterminal,
              (EXISTS (
                SELECT 1 FROM public.nara_source_payload_processing_jobs j
                LEFT JOIN public.industry_source_payload_job_links l ON l.processing_job_id=j.id
                LEFT JOIN public.industry_source_payloads p ON p.id=l.source_payload_id
                LEFT JOIN public.industry_source_payload_job_links prior ON prior.processing_job_id=l.prior_processing_job_id
                WHERE j.payload_type='INDUSTRY_MASTER' AND NOT COALESCE(
                  l.processing_job_id IS NOT NULL AND p.id IS NOT NULL
                  AND j.status IN ('RECEIVED','PROCESSING','RETRY_WAIT','PROCESSED','PARTIALLY_PROCESSED','FAILED')
                  AND ((l.origin='LEGACY' AND l.parser_contract_version='legacy-unversioned' AND l.saved_master_item_count IS NULL)
                    OR (l.origin IN ('INITIAL','REPROCESS') AND (l.parser_contract_version='industry-master-v2'
                      OR (?=129 AND l.parser_contract_version='industry-master-v3'))))
                  AND ((l.origin IN ('INITIAL','LEGACY') AND l.prior_processing_job_id IS NULL AND l.reprocess_key IS NULL)
                    OR (l.origin='REPROCESS' AND l.reprocess_key IS NOT NULL AND prior.processing_job_id<>l.processing_job_id
                      AND prior.source_payload_id=l.source_payload_id)),false)
              ) OR EXISTS (
                SELECT 1 FROM public.industry_source_payload_job_links l
                LEFT JOIN public.nara_source_payload_processing_jobs j ON j.id=l.processing_job_id
                WHERE j.id IS NULL OR j.payload_type IS DISTINCT FROM 'INDUSTRY_MASTER'
              ) OR EXISTS (
                SELECT 1 FROM public.industry_source_payloads p
                LEFT JOIN public.industry_source_payload_job_links current_link ON current_link.processing_job_id=p.current_processing_job_id
                LEFT JOIN public.industry_source_payload_job_links published ON published.processing_job_id=p.published_processing_job_id
                LEFT JOIN public.industry_master_sync_runs r ON r.id=p.sync_run_id
                WHERE current_link.source_payload_id IS DISTINCT FROM p.id
                   OR (p.published_processing_job_id IS NOT NULL AND (published.source_payload_id IS DISTINCT FROM p.id
                     OR p.published_processing_job_id IS DISTINCT FROM p.current_processing_job_id))
                   OR (p.sync_run_id IS NOT NULL AND r.id IS NULL)
              ) OR EXISTS (
                SELECT 1 FROM public.industry_master_sync_runs r WHERE NOT COALESCE(
                  (r.status='INCOMPLETE' AND r.parser_contract_version IS NULL)
                  OR ((r.status IN ('BLOCKED','APPLIED') OR (?=129 AND r.status='PARTIALLY_APPLIED'))
                    AND (r.parser_contract_version='industry-master-v2' OR (?=129 AND r.parser_contract_version='industry-master-v3'))),false)
              )) AS inconsistent
            """.trimIndent()
    }
}

/** 발견된 migration 파일 전체의 무결성을 먼저 확인하고 probe 경계 이하의 기대 이력만 만든다. */
internal object CutoverProbeMigrationCatalog {
    private val filenamePattern = Regex("V([1-9][0-9]*(?:[._][0-9]+)*)__.+\\.sql")

    /**
     * 모든 파일의 문법과 중복을 확인한 뒤 필수 경계와 알려진 전체 이력을 분리한다.
     * @param filenames classpath에서 발견한 전체 파일명. null 또는 잘못된 이름을 생략하지 않는다
     * @param boundary probe가 읽는 schema의 migration 경계이며 해당 버전 파일이 반드시 존재해야 한다
     * @return 경계 이하 필수 이력과 전체 알려진 이력의 원문 버전·파일명
     * @throws CutoverProbeFailure 파일 문법·버전 파싱·정규화 중복 또는 경계 파일 존재 검증 실패 시 SCHEMA_UNSUPPORTED
     */
    fun create(
        filenames: List<String?>,
        boundary: MigrationVersion,
    ): Catalog {
        val catalog = sortedMapOf<MigrationVersion, String>()
        // Flyway 비교 의미로 별칭 중복을 잡는다. 미래 파일을 먼저 제외하면 손상을 놓칠 수 있다.
        filenames.forEach { name ->
            val filename = name ?: unsupported()
            val match = filenamePattern.matchEntire(filename) ?: unsupported()
            val version =
                try {
                    MigrationVersion.fromVersion(match.groupValues[1])
                } catch (_: Exception) {
                    unsupported()
                }
            if (catalog.put(version, filename) != null) unsupported()
        }
        if (catalog.isEmpty() || boundary !in catalog) unsupported()
        return Catalog(
            required = catalog.filterKeys { it <= boundary }.mapKeys { (version, _) -> version.version },
            known = catalog.mapKeys { (version, _) -> version.version },
        )
    }

    /** 현재 writer 경계에서 필수인 이력과 후보 JAR이 아는 전체 이력이다. */
    data class Catalog(
        val required: Map<String, String>,
        val known: Map<String, String>,
    )

    private fun unsupported(): Nothing = throw CutoverProbeFailure(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED)
}

/** 접속 시작부터 읽기 전용인 JDBC 연결만 열고, snapshot 격리 및 각 조회의 상한을 고정한다. */
internal object CutoverProbeConnections {
    /**
     * DB role은 기존 writer 권한이어도 이 연결의 transaction은 SELECT만 허용한다.
     * @param credentials 운영 경계 검산이 끝난 메모리 접속 값
     * @return READ ONLY/REPEATABLE READ를 서버에서 확인한 연결. 호출자가 rollback/close를 소유한다
     * @throws SQLException 연결·설정·서버 읽기 전용 검산 실패
     */
    fun open(credentials: CutoverDatabaseCredentials): Connection {
        val properties =
            Properties().apply {
                setProperty("user", credentials.username)
                setProperty("password", credentials.password)
                setProperty("readOnly", "true")
                setProperty("readOnlyMode", "always")
                setProperty(
                    "options",
                    "-c default_transaction_read_only=on -c statement_timeout=5000 -c lock_timeout=1000 -c idle_in_transaction_session_timeout=10000",
                )
                setProperty("connectTimeout", "5")
                setProperty("socketTimeout", "10")
                setProperty("ApplicationName", "mate-cutover-probe")
            }
        val connection = DriverManager.getConnection(credentials.url, properties)
        try {
            connection.isReadOnly = true
            connection.transactionIsolation = Connection.TRANSACTION_REPEATABLE_READ
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                statement.queryTimeout = 5
                statement.execute("SET TRANSACTION READ ONLY")
                statement.execute("SET LOCAL statement_timeout='5s'")
                statement.execute("SET LOCAL lock_timeout='1s'")
                statement.execute("SET LOCAL idle_in_transaction_session_timeout='10s'")
                statement
                    .executeQuery(
                        "SELECT current_setting('transaction_read_only'),current_setting('transaction_isolation')",
                    ).use { rows ->
                        if (!rows.next() || rows.getString(1) != "on" || rows.getString(2) != "repeatable read" || rows.next()) {
                            throw SQLException("Read-only snapshot unavailable")
                        }
                    }
            }
            return connection
        } catch (failure: Exception) {
            runCatching { connection.close() }
            throw failure
        }
    }
}
