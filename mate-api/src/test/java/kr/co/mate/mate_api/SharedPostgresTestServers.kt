package kr.co.mate.mate_api

import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicLong

/**
 * Gradle test worker JVM 안에서 PostgreSQL 프로세스를 재사용합니다.
 *
 * Spring Context용 서버와 migration 검증용 서버를 분리해 migration test의 schema clean이
 * 실행 중인 Spring Context에 영향을 주지 않도록 합니다.
 */
object SharedPostgresTestServers {
    val application = SharedPostgresTestServer("application", prepareSchemaTemplate = true)
    val migration = SharedPostgresTestServer("migration", prepareSchemaTemplate = false)
}

/** PostgreSQL 컨테이너 하나에서 격리된 test database를 발급합니다. */
class SharedPostgresTestServer(
    private val databasePrefix: String,
    private val prepareSchemaTemplate: Boolean,
) {
    private val sequence = AtomicLong()
    private var schemaTemplateReady = false
    private var migrationBuilderReady = false
    private val migrationSnapshots = mutableMapOf<MigrationVersion, String>()
    private var availableMigrationVersions: List<MigrationVersion>? = null

    val container: PostgreSQLContainer by lazy {
        JvmSharedPostgreSQLContainer(DockerImageName.parse(POSTGRES_IMAGE)).apply { start() }
    }

    /** 고유한 database를 생성해 호출자에게 소유권을 넘깁니다. */
    @Synchronized
    fun createDatabase(): IsolatedPostgresTestDatabase {
        prepareSchemaTemplateIfNecessary()
        val databaseName = "mate_${databasePrefix}_${sequence.incrementAndGet()}"
        DriverManager.getConnection(adminJdbcUrl(), container.username, container.password).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE DATABASE $databaseName TEMPLATE ${container.databaseName}")
            }
        }
        return IsolatedPostgresTestDatabase(container, databaseName)
    }

    /**
     * Migration 계약 테스트가 공유하는 기본 database를 요청 버전의 immutable snapshot으로 교체합니다.
     * 각 migration은 builder database에서 JVM당 한 번만 실행되고 테스트별 초기화는 database 복제로 끝납니다.
     * @param version 기존 정수 migration 경계. 0은 빈 schema, null은 소수점 버전을 포함한 실제 최신 버전입니다.
     */
    @Synchronized
    fun resetMigrationDatabase(version: Int? = null) {
        check(!prepareSchemaTemplate) { "Migration database reset is unavailable on the application test server" }
        prepareMigrationBuilderIfNecessary()
        val versions = requireNotNull(availableMigrationVersions)
        val targetVersion = version?.let { MigrationVersion.fromVersion(it.toString()) } ?: versions.last()
        check(targetVersion == ZERO_MIGRATION_VERSION || targetVersion in versions) { "Unknown Flyway migration version: $targetVersion" }
        prepareMigrationSnapshot(targetVersion)
        replaceDatabase(container.databaseName, requireNotNull(migrationSnapshots[targetVersion]))
    }

    /** 애플리케이션 Context가 복제할 최신 Flyway schema를 서버당 한 번 준비합니다. */
    private fun prepareSchemaTemplateIfNecessary() {
        if (!prepareSchemaTemplate || schemaTemplateReady) return
        Flyway
            .configure()
            .dataSource(container.jdbcUrl, container.username, container.password)
            .locations(MIGRATION_LOCATION)
            .load()
            .migrate()
        schemaTemplateReady = true
    }

    /** 빈 builder와 V0 snapshot을 만들고 실제 migration 버전 목록을 한 번 읽습니다. */
    private fun prepareMigrationBuilderIfNecessary() {
        if (migrationBuilderReady) return
        createDatabaseFromTemplate(MIGRATION_BUILDER_DATABASE, "template0")
        createDatabaseFromTemplate(migrationSnapshotName(ZERO_MIGRATION_VERSION), MIGRATION_BUILDER_DATABASE)
        migrationSnapshots[ZERO_MIGRATION_VERSION] = migrationSnapshotName(ZERO_MIGRATION_VERSION)
        availableMigrationVersions =
            migrationFlyway(MIGRATION_BUILDER_DATABASE)
                .info()
                .all()
                .mapNotNull { it.version }
                .distinct()
                .sorted()
                .also { versions ->
                    check(versions.isNotEmpty()) { "No versioned Flyway migrations were found" }
                    // 실제 존재하는 하위 버전에서 요청 버전까지 이관하므로 중간 번호가 비어 있어도 된다.
                }
        migrationBuilderReady = true
    }

    /** 요청 버전을 가장 가까운 하위 snapshot에서 자동 생성해 새 migration에도 별도 등록 없이 대응합니다. */
    private fun prepareMigrationSnapshot(targetVersion: MigrationVersion) {
        if (targetVersion in migrationSnapshots) return

        val sourceVersion = migrationSnapshots.keys.filter { it < targetVersion }.maxOrNull() ?: ZERO_MIGRATION_VERSION
        replaceDatabase(MIGRATION_BUILDER_DATABASE, requireNotNull(migrationSnapshots[sourceVersion]))
        migrationFlyway(MIGRATION_BUILDER_DATABASE, targetVersion).migrate()

        val snapshotName = migrationSnapshotName(targetVersion)
        createDatabaseFromTemplate(snapshotName, MIGRATION_BUILDER_DATABASE)
        migrationSnapshots[targetVersion] = snapshotName
    }

    /** Flyway가 builder 연결을 닫은 뒤 PostgreSQL database template 복제를 수행합니다. */
    private fun createDatabaseFromTemplate(
        databaseName: String,
        templateName: String,
    ) {
        terminateConnections(templateName)
        adminStatement(
            "CREATE DATABASE ${quoteIdentifier(databaseName)} WITH " +
                "OWNER ${quoteIdentifier(container.username)} TEMPLATE ${quoteIdentifier(templateName)}",
        )
    }

    /** 테스트가 사용한 기본 database를 버전 snapshot으로 원자적으로 다시 만듭니다. */
    private fun replaceDatabase(
        databaseName: String,
        templateName: String,
    ) {
        terminateConnections(databaseName)
        adminStatement("DROP DATABASE IF EXISTS ${quoteIdentifier(databaseName)} WITH (FORCE)")
        createDatabaseFromTemplate(databaseName, templateName)
    }

    /** database 복제나 삭제를 막는 잔여 test connection을 관리 database에서 종료합니다. */
    private fun terminateConnections(databaseName: String) {
        DriverManager.getConnection(adminJdbcUrl(), container.username, container.password).use { connection ->
            connection
                .prepareStatement(
                    "SELECT pg_terminate_backend(pid) FROM pg_stat_activity " +
                        "WHERE datname = ? AND pid <> pg_backend_pid()",
                ).use { statement ->
                    statement.setString(1, databaseName)
                    statement.execute()
                }
        }
    }

    /** 관리 database에서 database-level DDL을 실행합니다. */
    private fun adminStatement(sql: String) {
        DriverManager.getConnection(adminJdbcUrl(), container.username, container.password).use { connection ->
            connection.createStatement().use { statement -> statement.execute(sql) }
        }
    }

    /** 지정한 builder database와 target version을 사용하는 Flyway를 만듭니다. */
    private fun migrationFlyway(
        databaseName: String,
        targetVersion: MigrationVersion? = null,
    ): Flyway {
        val configuration =
            Flyway
                .configure()
                .dataSource(databaseJdbcUrl(databaseName), container.username, container.password)
                .locations(MIGRATION_LOCATION)
        if (targetVersion != null) {
            configuration.target(targetVersion)
        }
        return configuration.load()
    }

    /** 컨테이너의 host와 port를 유지하면서 대상 database만 바꾼 JDBC URL을 만듭니다. */
    private fun databaseJdbcUrl(databaseName: String): String =
        "jdbc:postgresql://${container.host}:${container.getMappedPort(POSTGRES_PORT)}/$databaseName"

    /** 소수점 버전 전체를 이름에 포함하고 사용 지점에서 identifier를 quote해 서로 다른 snapshot을 구분한다. */
    private fun migrationSnapshotName(version: MigrationVersion): String = "mate_migration_snapshot_v$version"

    private fun quoteIdentifier(value: String): String = "\"${value.replace("\"", "\"\"")}\""

    /** template database와 분리된 관리용 PostgreSQL 접속 주소를 만듭니다. */
    private fun adminJdbcUrl(): String = "jdbc:postgresql://${container.host}:${container.getMappedPort(POSTGRES_PORT)}/postgres"

    private companion object {
        private val ZERO_MIGRATION_VERSION = MigrationVersion.fromVersion("0")
        private const val POSTGRES_IMAGE = "postgres:16"
        private const val POSTGRES_PORT = 5432
        private const val MIGRATION_LOCATION = "classpath:db/migration"
        private const val MIGRATION_BUILDER_DATABASE = "mate_migration_builder"
    }
}

/** JUnit class 종료 시에는 유지하고 Testcontainers JVM 정리기에 수명을 맡기는 컨테이너입니다. */
private class JvmSharedPostgreSQLContainer(
    imageName: DockerImageName,
) : PostgreSQLContainer(imageName) {
    /** 여러 test class가 같은 서버를 사용하므로 class 단위 stop 요청은 무시합니다. */
    override fun stop() = Unit
}

/** Spring Context가 소유하는 독립 database와 접속 정보를 관리합니다. */
class IsolatedPostgresTestDatabase internal constructor(
    private val container: PostgreSQLContainer,
    private val databaseName: String,
) : AutoCloseable {
    val username: String = container.username
    val password: String = container.password
    val jdbcUrl: String = "jdbc:postgresql://${container.host}:${container.getMappedPort(POSTGRES_PORT)}/$databaseName"

    /** Context 종료 후 연결을 강제로 정리하고 발급한 database만 삭제합니다. */
    override fun close() {
        val adminJdbcUrl = "jdbc:postgresql://${container.host}:${container.getMappedPort(POSTGRES_PORT)}/postgres"
        DriverManager.getConnection(adminJdbcUrl, username, password).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("DROP DATABASE IF EXISTS $databaseName WITH (FORCE)")
            }
        }
    }

    private companion object {
        private const val POSTGRES_PORT = 5432
    }
}
