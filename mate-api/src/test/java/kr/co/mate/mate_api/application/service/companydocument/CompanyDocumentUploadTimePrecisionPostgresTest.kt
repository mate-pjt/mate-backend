package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.IsolatedPostgresTestDatabase
import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.adapter.out.persistence.companydocument.CompanyDocumentUploadPersistenceAdapter
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentCommand
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentResult
import kr.co.mate.mate_api.application.port.input.companydocument.CreateCompanyDocumentVersionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.sql.Connection
import java.sql.DriverManager
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CompanyDocumentUploadTimePrecisionPostgresTest {
    private lateinit var database: IsolatedPostgresTestDatabase
    private lateinit var connection: Connection
    private lateinit var dsl: DSLContext
    private lateinit var persistence: CompanyDocumentUploadPersistenceAdapter
    private lateinit var storage: RecordingStorage
    private var accountId = 0L
    private val ticketIssuer get() = CompanyDocumentUploadTicketIssuer(persistence, storage)

    @BeforeAll
    fun openDatabase() {
        database = SharedPostgresTestServers.application.createDatabase()
        connection = DriverManager.getConnection(database.jdbcUrl, database.username, database.password)
        dsl = DSL.using(connection, SQLDialect.POSTGRES)
        persistence = CompanyDocumentUploadPersistenceAdapter(dsl)
    }

    @AfterAll
    fun closeDatabase() {
        try {
            if (::connection.isInitialized) connection.close()
        } finally {
            if (::database.isInitialized) database.close()
        }
    }

    @BeforeEach
    fun setUp() {
        dsl.execute("TRUNCATE TABLE company_documents, accounts CASCADE")
        accountId =
            requireNotNull(
                dsl.fetchOne("INSERT INTO accounts (email, status) VALUES ('precision@example.test', 'ACTIVE') RETURNING id"),
            ).get(0, Long::class.java)
        storage = RecordingStorage()
    }

    @Test
    fun `정규화하지 않은 nano 만료는 PostgreSQL 왕복에서 10분 상한을 초과한다`() {
        val now = OffsetDateTime.parse("2026-08-12T12:00:00.123456789Z")
        val expiresAt =
            requireNotNull(dsl.fetchOne("SELECT CAST(? AS timestamptz)", now.plusMinutes(10)))
                .get(0, OffsetDateTime::class.java)

        assertThat(Duration.between(now, expiresAt)).isEqualTo(Duration.ofSeconds(600).plusNanos(211))
    }

    @ParameterizedTest
    @CsvSource("false,123456789", "true,123456789", "false,999999789", "true,999999789")
    fun `최초와 교체 생성은 DB 왕복 뒤 정확히 10분이며 같은 키는 같은 행을 재사용한다`(
        replacement: Boolean,
        nano: Int,
    ) {
        val now = BASE.withNano(nano)
        val expected = BASE.withNano(nano / 1000 * 1000)
        val create = creator(replacement)

        val first = create(now)
        val replay = create(now)

        assertThat(storage.durations).containsExactly(Duration.ofMinutes(10), Duration.ofMinutes(10))
        assertThat(first.upload.expiresAt).isEqualTo(expected.plusMinutes(10))
        assertThat(first.sessionExpiresAt).isEqualTo(expected.plusMinutes(30))
        assertThat(replay.documentId).isEqualTo(first.documentId)
        assertThat(replay.versionId).isEqualTo(first.versionId)
        assertThat(replay.versionNumber).isEqualTo(if (replacement) 2 else 1)
        assertThat(timestamp(first.versionId, "upload_url_issued_at")).isEqualTo(expected)
        assertThat(timestamp(first.versionId, "created_at")).isEqualTo(expected)
        assertThat(timestamp(first.versionId, "upload_session_expires_at")).isEqualTo(expected.plusMinutes(30))
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `기존 microsecond 행의 재시도와 nano 시각 URL 갱신은 세션을 연장하지 않는다`(replacement: Boolean) {
        val create = creator(replacement)
        val first = create(BASE)
        storage.durations.clear()

        val replay = create(BASE.plusSeconds(1).plusNanos(789))
        val renewed = create(BASE.plusMinutes(11).plusNanos(789))

        assertThat(storage.durations).containsExactly(Duration.ofSeconds(599), Duration.ofMinutes(10))
        assertThat(replay.versionId).isEqualTo(first.versionId)
        assertThat(renewed.versionId).isEqualTo(first.versionId)
        assertThat(renewed.upload.expiresAt).isEqualTo(BASE.plusMinutes(21))
        assertThat(renewed.sessionExpiresAt).isEqualTo(first.sessionExpiresAt)
        assertThat(timestamp(first.versionId, "upload_url_issued_at")).isEqualTo(BASE.plusMinutes(11))
        assertThat(timestamp(first.versionId, "upload_session_expires_at")).isEqualTo(first.sessionExpiresAt)
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `세션 종료가 가까우면 URL 만료를 원래 세션 종료로 제한한다`(replacement: Boolean) {
        val create = creator(replacement)
        val first = create(BASE)
        storage.durations.clear()

        val renewed = create(BASE.plusMinutes(25).plusNanos(789))

        assertThat(storage.durations).containsExactly(Duration.ofMinutes(5))
        assertThat(renewed.upload.expiresAt).isEqualTo(first.sessionExpiresAt)
        assertThat(renewed.sessionExpiresAt).isEqualTo(first.sessionExpiresAt)
        assertThat(timestamp(first.versionId, "upload_url_expires_at")).isEqualTo(first.sessionExpiresAt)
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `정규화 기준 세션 잔여 1초는 발급하고 1초 미만은 거절한다`(replacement: Boolean) {
        val create = creator(replacement)
        val first = create(BASE)
        storage.durations.clear()
        val boundary = first.sessionExpiresAt.minusSeconds(1)

        val last = create(boundary.plusNanos(789))
        assertThat(last.upload.expiresAt).isEqualTo(first.sessionExpiresAt)
        assertThat(storage.durations).containsExactly(Duration.ofSeconds(1))

        assertThatThrownBy { create(boundary.plusNanos(1000)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.UPLOAD_SESSION_EXPIRED)
            }
        assertThatThrownBy { create(first.sessionExpiresAt) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.UPLOAD_SESSION_EXPIRED)
            }
        assertThat(storage.durations).hasSize(1)
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `URL 잔여 1초는 재사용하고 그보다 짧으면 세션 안에서 갱신한다`(replacement: Boolean) {
        val create = creator(replacement)
        val first = create(BASE)
        storage.durations.clear()
        val boundary = first.upload.expiresAt.minusSeconds(1)

        val replay = create(boundary.plusNanos(789))
        val renewed = create(boundary.plusNanos(1789))

        assertThat(replay.upload.expiresAt).isEqualTo(first.upload.expiresAt)
        assertThat(renewed.upload.expiresAt).isEqualTo(boundary.plusNanos(1000).plusMinutes(10))
        assertThat(renewed.sessionExpiresAt).isEqualTo(first.sessionExpiresAt)
        assertThat(storage.durations).containsExactly(Duration.ofSeconds(1), Duration.ofMinutes(10))
    }

    private fun creator(replacement: Boolean): (OffsetDateTime) -> CreateCompanyDocumentResult {
        val key = UUID.randomUUID()
        if (!replacement) {
            return { now ->
                CreateCompanyDocumentService(persistence, storage, ticketIssuer, clock(now))
                    .create(CreateCompanyDocumentCommand(accountId, key, UPLOAD))
            }
        }
        val current =
            CreateCompanyDocumentService(persistence, storage, ticketIssuer, clock(BASE.minusHours(1)))
                .create(CreateCompanyDocumentCommand(accountId, UUID.randomUUID(), UPLOAD))
        storage.durations.clear()
        val command = CreateCompanyDocumentVersionCommand(accountId, current.documentId, current.versionId, key, UPLOAD)
        return { now ->
            CreateCompanyDocumentVersionService(persistence, storage, ticketIssuer, clock(now)).create(command)
        }
    }

    private fun timestamp(
        versionId: UUID,
        column: String,
    ): OffsetDateTime =
        requireNotNull(dsl.fetchOne("SELECT $column FROM company_document_versions WHERE id = ?", versionId))
            .get(0, OffsetDateTime::class.java)

    private fun clock(now: OffsetDateTime): Clock = Clock.fixed(now.toInstant(), now.offset)

    private class RecordingStorage : CompanyDocumentStoragePort {
        val durations = mutableListOf<Duration>()

        override fun resolveUploadLocation(
            documentId: UUID,
            versionId: UUID,
            createdAt: OffsetDateTime,
        ) = CompanyDocumentStorageLocation("test-bucket", "quarantine/company-documents/2026/08/$documentId/$versionId")

        override fun createUploadTicket(command: CompanyDocumentPresignCommand): CompanyDocumentUploadTicket {
            assertThat(command.signatureDuration).isBetween(Duration.ofSeconds(1), Duration.ofMinutes(10))
            durations += command.signatureDuration
            return CompanyDocumentUploadTicket("PUT", "https://storage.example.test/upload", emptyMap(), command.expiresAt)
        }

        override fun inspectUploadedObject(location: CompanyDocumentStorageLocation): CompanyDocumentObjectInspection =
            error("업로드 시간 검증에서는 호출하지 않는다")

        override fun deleteRejectedObjectVersion(
            location: CompanyDocumentStorageLocation,
            versionId: CompanyDocumentStorageVersionId,
        ): Boolean = error("업로드 시간 검증에서는 호출하지 않는다")
    }

    private companion object {
        val BASE: OffsetDateTime = OffsetDateTime.parse("2026-08-12T12:00:00.123456Z")
        val UPLOAD =
            CompanyDocumentUpload.of(
                "BUSINESS_REGISTRATION",
                "document.pdf",
                "application/pdf",
                1024,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            )
    }
}
