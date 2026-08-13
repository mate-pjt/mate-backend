package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companydocument.ActiveCompanyDocumentSeriesConflictException
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectCleanupPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentQuarantinePurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.InitialCompanyDocumentSaveCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RejectCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RenewCompanyDocumentUploadUrlCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadFailureCode
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.sql.DataSource

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyDocumentUploadPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyDocumentUploadPersistencePort

    @Autowired
    private lateinit var completionPort: CompanyDocumentCompletionPersistencePort

    @Autowired
    private lateinit var cleanupPort: CompanyDocumentObjectCleanupPersistencePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var dataSource: DataSource

    private var accountId: Long = 0

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE company_documents, accounts CASCADE")
        accountId = insertAccount("document-persistence@example.com")
    }

    @Test
    fun `순차 중복은 같은 row를 반환하고 다른 멱등 키의 ACTIVE series는 거부한다`() {
        val first = port.createOrFind(command(IDEMPOTENCY_KEY))
        val duplicate = port.createOrFind(command(IDEMPOTENCY_KEY))

        assertThat(duplicate).isEqualTo(first)
        assertThatThrownBy { port.createOrFind(command(UUID.randomUUID())) }
            .isInstanceOf(ActiveCompanyDocumentSeriesConflictException::class.java)
    }

    @Test
    fun `동시 같은 멱등 요청은 DB unique와 재조회로 하나의 document version에 수렴한다`() {
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                (1..2).map {
                    executor.submit<CompanyDocumentUploadRecord> {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS))
                        port.createOrFind(command(IDEMPOTENCY_KEY))
                    }
                }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            val records = futures.map { it.get(20, TimeUnit.SECONDS) }

            assertThat(records.map { it.documentId }.distinct()).hasSize(1)
            assertThat(records.map { it.versionId }.distinct()).hasSize(1)
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM company_documents", Long::class.java)).isEqualTo(1L)
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM company_document_versions", Long::class.java)).isEqualTo(1L)
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `최초 생성 commit 응답이 유실되면 멱등 행과 current pointer를 재조회한다`() {
        val command = command(IDEMPOTENCY_KEY)
        val adapter =
            CompanyDocumentUploadPersistenceAdapter(
                commitResponseLostDsl(DSL.using(dataSource, SQLDialect.POSTGRES)),
            )

        val saved = adapter.createOrFind(command)

        assertThat(saved.documentId).isEqualTo(command.documentId)
        assertThat(saved.versionId).isEqualTo(command.versionId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT current_version_id FROM company_documents WHERE id=?",
                UUID::class.java,
                saved.documentId,
            ),
        ).isEqualTo(saved.versionId)
    }

    @Test
    fun `무결성 거절은 즉시 삭제 결과와 무관하게 quarantine key purge를 durable하게 예약한다`() {
        val saved = port.createOrFind(command(IDEMPOTENCY_KEY))

        val rejected =
            completionPort.rejectIntegrity(
                RejectCompanyDocumentUploadCommand(
                    CompanyDocumentCompletionQuery(accountId, saved.documentId, saved.versionId),
                    CompanyDocumentUploadFailureCode.UPLOAD_INTEGRITY_MISMATCH,
                    NOW.plusSeconds(1),
                ),
            )

        assertThat(rejected?.status).isEqualTo(CompanyDocumentVersionStatus.REUPLOAD_REQUIRED)
        val purge = requireNotNull(cleanupPort.findNextPendingQuarantinePurge())
        assertThat(purge.versionId).isEqualTo(saved.versionId)
        assertThat(purge.storageLocation).isEqualTo(saved.storageLocation)
        assertThat(
            cleanupPort.completeQuarantinePurge(
                CompleteCompanyDocumentQuarantinePurgeCommand(purge.versionId, purge.storageLocation),
            ),
        ).isTrue()
        assertThat(cleanupPort.findNextPendingQuarantinePurge()).isNull()
    }

    @Test
    fun `만료된 URL 발급 창은 session 안에서만 원자적으로 갱신한다`() {
        val saved = port.createOrFind(command(IDEMPOTENCY_KEY))
        val issuedAt = NOW.plusMinutes(11)

        val renewed =
            port.renewUploadUrl(
                RenewCompanyDocumentUploadUrlCommand(saved.versionId, issuedAt, issuedAt.plusMinutes(10)),
            )

        assertThat(renewed?.uploadUrlIssuedAt).isEqualTo(issuedAt)
        assertThat(renewed?.uploadUrlExpiresAt).isEqualTo(issuedAt.plusMinutes(10))
        assertThat(
            port.renewUploadUrl(
                RenewCompanyDocumentUploadUrlCommand(saved.versionId, NOW.plusMinutes(30), NOW.plusMinutes(30).plusSeconds(1)),
            ),
        ).isNull()
    }

    private fun command(idempotencyKey: UUID): InitialCompanyDocumentSaveCommand {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        return InitialCompanyDocumentSaveCommand(
            documentId = documentId,
            versionId = versionId,
            uploaderAccountId = accountId,
            idempotencyKey = idempotencyKey,
            upload = UPLOAD,
            storageLocation =
                CompanyDocumentStorageLocation(
                    "private-bucket",
                    "quarantine/company-documents/2026/08/$documentId/$versionId",
                ),
            uploadUrlIssuedAt = NOW,
            uploadUrlExpiresAt = NOW.plusMinutes(10),
            uploadSessionExpiresAt = NOW.plusMinutes(30),
            createdAt = NOW,
        )
    }

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun commitResponseLostDsl(delegate: DSLContext): DSLContext {
        val failed = AtomicBoolean(false)
        return Proxy.newProxyInstance(
            DSLContext::class.java.classLoader,
            arrayOf(DSLContext::class.java),
        ) { _, method, arguments ->
            val result =
                try {
                    method.invoke(delegate, *(arguments ?: emptyArray()))
                } catch (exception: InvocationTargetException) {
                    throw exception.targetException
                }
            if (method.name == "transaction" && failed.compareAndSet(false, true)) {
                throw DataAccessResourceFailureException("simulated commit response loss")
            }
            result
        } as DSLContext
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T21:00:00+09:00")
        val IDEMPOTENCY_KEY: UUID = UUID.fromString("00000000-0000-0000-0000-000000000074")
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
