package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectCleanupPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementSaveCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentQuarantinePurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.InitialCompanyDocumentSaveCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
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
import org.springframework.dao.DataAccessException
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
class CompanyDocumentReplacementPersistenceAdapterTest {
    @Autowired
    private lateinit var replacementPort: CompanyDocumentReplacementPersistencePort

    @Autowired
    private lateinit var uploadPort: CompanyDocumentUploadPersistencePort

    @Autowired
    private lateinit var cleanupPort: CompanyDocumentObjectCleanupPersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var dataSource: DataSource

    private var ownerId: Long = 0

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE company_documents, accounts CASCADE")
        ownerId = insertAccount("owner")
    }

    @Test
    fun `owner 생성과 같은 payload replay는 candidate v2로 수렴하고 current를 유지한다`() {
        val current = createCurrent()
        val command = replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId)

        val first = replacementPort.createOrFindCandidate(command)
        val replay = replacementPort.createOrFindCandidate(command.copy(versionId = UUID.randomUUID()))

        assertThat(first).isInstanceOf(CompanyDocumentReplacementOutcome.Accepted::class.java)
        assertThat(replay).isEqualTo(first)
        val accepted = first as CompanyDocumentReplacementOutcome.Accepted
        assertThat(accepted.record.versionNumber).isEqualTo(2)
        assertThat(accepted.record.replacesVersionId).isEqualTo(current.versionId)
        assertThat(pointer(current.documentId, "current_version_id")).isEqualTo(current.versionId)
        assertThat(pointer(current.documentId, "replacement_candidate_version_id")).isEqualTo(accepted.record.versionId)
        assertThat(activatedAt(accepted.record.versionId)).isNull()
    }

    @Test
    fun `outsider와 stale current는 각각 not found와 conflict outcome이고 active candidate는 새 key를 막는다`() {
        val outsider = insertAccount("outsider")
        val current = createCurrent()

        assertThat(
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, current.versionId, UUID.randomUUID(), outsider),
            ),
        ).isEqualTo(CompanyDocumentReplacementOutcome.NotFound)
        assertThat(
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, UUID.randomUUID(), UUID.randomUUID(), ownerId),
            ),
        ).isEqualTo(CompanyDocumentReplacementOutcome.StaleCurrent)

        replacementPort.createOrFindCandidate(replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId))
        assertThat(
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId),
            ),
        ).isEqualTo(CompanyDocumentReplacementOutcome.CandidateConflict)
    }

    @Test
    fun `terminal failed candidate 뒤에는 max version 다음 번호로 v3를 만든다`() {
        val current = createCurrent()
        val first =
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId),
            ) as CompanyDocumentReplacementOutcome.Accepted
        jdbc.update(
            "UPDATE company_document_versions SET status='REUPLOAD_REQUIRED', failure_code='UPLOAD_INTEGRITY_MISMATCH', updated_at=? WHERE id=?",
            first.record.uploadUrlIssuedAt.plusSeconds(1),
            first.record.versionId,
        )

        val next =
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId),
            ) as CompanyDocumentReplacementOutcome.Accepted

        assertThat(next.record.versionNumber).isEqualTo(3)
        assertThat(next.record.replacesVersionId).isEqualTo(current.versionId)
        assertThat(quarantinePurgePending(first.record.versionId)).isTrue()
    }

    @Test
    fun `OCR 실패 candidate를 교체하면 quarantine key 전체 purge를 예약한다`() {
        val current = createCurrent()
        val first =
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId),
            ) as CompanyDocumentReplacementOutcome.Accepted
        val failedAt = first.record.uploadUrlIssuedAt.plusSeconds(1)
        jdbc.update(
            """
            UPDATE company_document_versions
            SET status='OCR_FAILED', confirmed_content_type=declared_content_type,
                confirmed_size_bytes=declared_size_bytes, storage_version_id='source-version',
                storage_encryption='AES256', storage_uploaded_at=?, upload_confirmed_at=?,
                failure_code='PROCESSING_TIMEOUT', ocr_retry_expires_at=?,
                quarantine_storage_bucket=storage_bucket, quarantine_storage_key=storage_key,
                quarantine_storage_version_id='source-version', updated_at=?
            WHERE id=?
            """.trimIndent(),
            failedAt,
            failedAt,
            failedAt.plusHours(24),
            failedAt,
            first.record.versionId,
        )

        replacementPort.createOrFindCandidate(
            replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId),
        )

        assertThat(quarantinePurgePending(first.record.versionId)).isTrue()
    }

    @Test
    fun `검증 재시도 기간이 만료된 candidate는 v3로 교체하고 기존 managed exact version cleanup을 예약한다`() {
        val createdAt = OffsetDateTime.now().minusDays(4)
        val current = createCurrent(createdAt = createdAt)
        val first =
            replacementPort.createOrFindCandidate(
                replacement(
                    current.documentId,
                    current.versionId,
                    UUID.randomUUID(),
                    ownerId,
                    createdAt.plusHours(1),
                ),
            ) as CompanyDocumentReplacementOutcome.Accepted
        val failedAt = createdAt.plusHours(2)
        val managedKey = "managed/company-documents/2026/08/${current.documentId}/${first.record.versionId}"
        jdbc.update(
            """
            UPDATE company_document_versions
            SET status='VERIFICATION_FAILED', confirmed_content_type=declared_content_type,
                confirmed_size_bytes=declared_size_bytes, storage_bucket='private-bucket', storage_key=?,
                storage_version_id='managed-version', storage_encryption='AES256', storage_uploaded_at=?,
                upload_confirmed_at=?, failure_code='NTS_UNAVAILABLE', verification_retry_expires_at=?,
                quarantine_storage_bucket='private-bucket', quarantine_storage_key=?,
                quarantine_storage_version_id='source-version', updated_at=?
            WHERE id=?
            """.trimIndent(),
            managedKey,
            failedAt,
            failedAt,
            failedAt.plusHours(24),
            first.record.storageLocation.key,
            failedAt,
            first.record.versionId,
        )

        val next =
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId),
            ) as CompanyDocumentReplacementOutcome.Accepted

        assertThat(next.record.versionNumber).isEqualTo(3)
        assertThat(
            jdbc.queryForObject(
                "SELECT managed_cleanup_pending FROM company_document_versions WHERE id=?",
                Boolean::class.java,
                first.record.versionId,
            ),
        ).isTrue()
        assertThat(quarantinePurgePending(first.record.versionId)).isFalse()
    }

    @Test
    fun `upload session이 만료된 candidate는 새 key의 v3 생성을 막지 않는다`() {
        val currentCreatedAt = OffsetDateTime.now().minusHours(2)
        val current = createCurrent(createdAt = currentCreatedAt)
        val expiredCreatedAt = currentCreatedAt.plusMinutes(30)
        val first =
            replacementPort.createOrFindCandidate(
                replacement(
                    current.documentId,
                    current.versionId,
                    UUID.randomUUID(),
                    ownerId,
                    expiredCreatedAt,
                ),
            ) as CompanyDocumentReplacementOutcome.Accepted

        val next =
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId),
            ) as CompanyDocumentReplacementOutcome.Accepted

        assertThat(next.record.versionNumber).isEqualTo(3)
        assertThat(pointer(current.documentId, "replacement_candidate_version_id")).isEqualTo(next.record.versionId)
        assertThat(quarantinePurgePending(first.record.versionId)).isTrue()
        val purge = requireNotNull(cleanupPort.findNextPendingQuarantinePurge())
        assertThat(purge.versionId).isEqualTo(first.record.versionId)
        assertThat(
            cleanupPort.completeQuarantinePurge(
                CompleteCompanyDocumentQuarantinePurgeCommand(
                    purge.versionId,
                    CompanyDocumentStorageLocation(purge.storageLocation.bucket, "quarantine/company-documents/stale"),
                ),
            ),
        ).isFalse()
        assertThat(
            cleanupPort.completeQuarantinePurge(CompleteCompanyDocumentQuarantinePurgeCommand(purge.versionId, purge.storageLocation)),
        ).isTrue()
        assertThat(quarantinePurgePending(first.record.versionId)).isFalse()
    }

    @Test
    fun `replacement commit 응답이 유실되면 멱등 행과 candidate pointer를 재조회한다`() {
        val current = createCurrent()
        val command =
            replacement(
                current.documentId,
                current.versionId,
                UUID.randomUUID(),
                ownerId,
            )
        val adapter =
            CompanyDocumentUploadPersistenceAdapter(
                commitResponseLostDsl(DSL.using(dataSource, SQLDialect.POSTGRES)),
            )

        val outcome = adapter.createOrFindCandidate(command)

        assertThat(outcome).isInstanceOf(CompanyDocumentReplacementOutcome.Accepted::class.java)
        val saved = (outcome as CompanyDocumentReplacementOutcome.Accepted).record
        assertThat(saved.versionId).isEqualTo(command.versionId)
        assertThat(pointer(current.documentId, "replacement_candidate_version_id")).isEqualTo(saved.versionId)
    }

    @Test
    fun `replacement commit 응답 유실 뒤 candidate pointer가 바뀌면 성공으로 복구하지 않는다`() {
        val current = createCurrent()
        val command = replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId)
        val adapter =
            CompanyDocumentUploadPersistenceAdapter(
                commitResponseLostDsl(DSL.using(dataSource, SQLDialect.POSTGRES)) {
                    jdbc.update(
                        "UPDATE company_documents SET replacement_candidate_version_id=NULL WHERE id=?",
                        current.documentId,
                    )
                },
            )

        val outcome = adapter.createOrFindCandidate(command)

        assertThat(outcome).isEqualTo(CompanyDocumentReplacementOutcome.CandidateConflict)
        assertThat(pointer(current.documentId, "replacement_candidate_version_id")).isNull()
    }

    @Test
    fun `replacement commit 응답 유실 뒤 문서가 삭제되면 기존 candidate를 복구하지 않는다`() {
        val current = createCurrent()
        val command = replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId)
        val deletedAt = command.createdAt.plusMinutes(1)
        val adapter =
            CompanyDocumentUploadPersistenceAdapter(
                commitResponseLostDsl(DSL.using(dataSource, SQLDialect.POSTGRES)) {
                    jdbc.update(
                        """
                        UPDATE company_documents
                        SET status='DELETED', deleted_at=?, purge_after=?, purge_state='PENDING',
                            purge_attempt_count=0, purge_next_attempt_at=?, updated_at=?
                        WHERE id=?
                        """.trimIndent(),
                        deletedAt,
                        deletedAt.plusDays(30),
                        deletedAt.plusDays(30),
                        deletedAt,
                        current.documentId,
                    )
                },
            )

        val outcome = adapter.createOrFindCandidate(command)

        assertThat(outcome).isEqualTo(CompanyDocumentReplacementOutcome.NotFound)
        assertThat(pointer(current.documentId, "replacement_candidate_version_id")).isEqualTo(command.versionId)
    }

    @Test
    fun `replacement 복구 중 회사 권한이 해제되면 기존 candidate가 있어도 not found다`() {
        val admin = insertAccount("revoked-admin")
        val current = createCurrent()
        val companyId = insertCompany()
        jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, current.documentId)
        insertMembership(ownerId, companyId, "AGENT", "ACTIVE")
        insertMembership(admin, companyId, "ADMIN", "ACTIVE")
        val command = replacement(current.documentId, current.versionId, UUID.randomUUID(), admin)
        assertThat(replacementPort.createOrFindCandidate(command))
            .isInstanceOf(CompanyDocumentReplacementOutcome.Accepted::class.java)
        jdbc.update(
            """
            UPDATE company_memberships
            SET status='LEFT', ended_at=?, ended_by_account_id=?, updated_at=?
            WHERE company_id=? AND account_id=?
            """.trimIndent(),
            NOW.plusMinutes(1),
            ownerId,
            NOW.plusMinutes(1),
            companyId,
            admin,
        )
        val recoveryAdapter =
            CompanyDocumentUploadPersistenceAdapter(
                commitResponseLostDsl(DSL.using(dataSource, SQLDialect.POSTGRES)),
            )

        val recovered = recoveryAdapter.createOrFindCandidate(command.copy(versionId = UUID.randomUUID()))

        assertThat(recovered).isEqualTo(CompanyDocumentReplacementOutcome.NotFound)
        assertThat(pointer(current.documentId, "replacement_candidate_version_id")).isEqualTo(command.versionId)
    }

    @Test
    fun `서로 다른 key의 동시 생성은 단일 candidate 한 건만 허용한다`() {
        val current = createCurrent()
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                (1..2).map {
                    executor.submit<CompanyDocumentReplacementOutcome> {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS))
                        replacementPort.createOrFindCandidate(
                            replacement(current.documentId, current.versionId, UUID.randomUUID(), ownerId),
                        )
                    }
                }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            val outcomes = futures.map { it.get(20, TimeUnit.SECONDS) }
            assertThat(outcomes.count { it is CompanyDocumentReplacementOutcome.Accepted }).isEqualTo(1)
            assertThat(outcomes.count { it == CompanyDocumentReplacementOutcome.CandidateConflict }).isEqualTo(1)
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `회사 귀속 후 ACTIVE ADMIN과 current uploader만 생성하고 viewer와 LEFT는 not found다`() {
        val admin = insertAccount("admin")
        val viewer = insertAccount("viewer")
        val left = insertAccount("left")
        val current = createCurrent()
        val companyId = insertCompany()
        jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, current.documentId)
        insertMembership(ownerId, companyId, "AGENT", "ACTIVE")
        insertMembership(admin, companyId, "ADMIN", "ACTIVE")
        insertMembership(viewer, companyId, "VIEWER", "ACTIVE")
        insertMembership(left, companyId, "ADMIN", "LEFT")

        assertThat(
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, current.versionId, UUID.randomUUID(), viewer),
            ),
        ).isEqualTo(CompanyDocumentReplacementOutcome.NotFound)
        assertThat(
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, current.versionId, UUID.randomUUID(), left),
            ),
        ).isEqualTo(CompanyDocumentReplacementOutcome.NotFound)
        assertThat(
            replacementPort.createOrFindCandidate(
                replacement(current.documentId, current.versionId, UUID.randomUUID(), admin),
            ),
        ).isInstanceOf(CompanyDocumentReplacementOutcome.Accepted::class.java)
    }

    @Test
    fun `DB는 candidate와 replaces를 같은 document로 제한하고 회사별 ACTIVE series 하나만 허용한다`() {
        val first = createCurrent()
        val otherOwner = insertAccount("other-owner")
        val second = createCurrent(otherOwner)

        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_documents SET replacement_candidate_version_id=current_version_id WHERE id=?",
                first.documentId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_documents SET replacement_candidate_version_id=? WHERE id=?",
                second.versionId,
                first.documentId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy { insertRawReplacement(first.documentId, second.versionId, ownerId) }
            .isInstanceOf(DataAccessException::class.java)

        val companyId = insertCompany()
        jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, first.documentId)
        assertThatThrownBy {
            jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, second.documentId)
        }.isInstanceOf(DataAccessException::class.java)
    }

    private fun createCurrent(
        accountId: Long = ownerId,
        createdAt: OffsetDateTime = NOW,
    ) = uploadPort.createOrFind(
        InitialCompanyDocumentSaveCommand(
            UUID.randomUUID(),
            UUID.randomUUID(),
            accountId,
            UUID.randomUUID(),
            UPLOAD,
            location(UUID.randomUUID(), UUID.randomUUID()),
            createdAt,
            createdAt.plusMinutes(10),
            createdAt.plusMinutes(30),
            createdAt,
        ).let { command ->
            command.copy(storageLocation = location(command.documentId, command.versionId))
        },
    )

    private fun insertRawReplacement(
        documentId: UUID,
        replacesVersionId: UUID,
        uploaderAccountId: Long,
    ) {
        val versionId = UUID.randomUUID()
        val createdAt = NOW.plusHours(2)
        jdbc.update(
            """
            INSERT INTO company_document_versions
                (id, document_id, version_number, replaces_version_id, uploader_account_id, idempotency_key, status,
                 original_filename, declared_content_type, declared_size_bytes, sha256, storage_bucket, storage_key,
                 upload_url_issued_at, upload_url_expires_at, upload_session_expires_at, created_at, updated_at)
            VALUES (?, ?, 2, ?, ?, ?, 'UPLOAD_READY', 'document.pdf', 'application/pdf', 1024, ?, 'private-bucket', ?,
                    ?, ?, ?, ?, ?)
            """.trimIndent(),
            versionId,
            documentId,
            replacesVersionId,
            uploaderAccountId,
            UUID.randomUUID(),
            UPLOAD.sha256,
            "quarantine/company-documents/2026/08/$documentId/$versionId",
            createdAt,
            createdAt.plusMinutes(10),
            createdAt.plusMinutes(30),
            createdAt,
            createdAt,
        )
    }

    private fun replacement(
        documentId: UUID,
        replacesVersionId: UUID,
        key: UUID,
        accountId: Long,
        createdAt: OffsetDateTime = NOW.plusHours(1),
    ): CompanyDocumentReplacementSaveCommand {
        val versionId = UUID.randomUUID()
        return CompanyDocumentReplacementSaveCommand(
            documentId,
            versionId,
            replacesVersionId,
            accountId,
            key,
            UPLOAD,
            location(documentId, versionId),
            createdAt,
            createdAt.plusMinutes(10),
            createdAt.plusMinutes(30),
            createdAt,
        )
    }

    private fun location(
        documentId: UUID,
        versionId: UUID,
    ) = CompanyDocumentStorageLocation(
        "private-bucket",
        "quarantine/company-documents/2026/08/$documentId/$versionId",
    )

    private fun pointer(
        documentId: UUID,
        column: String,
    ): UUID? = jdbc.queryForObject("SELECT $column FROM company_documents WHERE id=?", UUID::class.java, documentId)

    private fun activatedAt(versionId: UUID): OffsetDateTime? =
        jdbc.queryForObject("SELECT activated_at FROM company_document_versions WHERE id=?", OffsetDateTime::class.java, versionId)

    private fun quarantinePurgePending(versionId: UUID): Boolean =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT quarantine_purge_pending FROM company_document_versions WHERE id=?",
                Boolean::class.java,
                versionId,
            ),
        )

    private fun commitResponseLostDsl(
        delegate: DSLContext,
        afterCommit: () -> Unit = {},
    ): DSLContext {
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
            if (method.name == "transactionResult" && failed.compareAndSet(false, true)) {
                afterCommit()
                throw DataAccessResourceFailureException("simulated commit response loss")
            }
            result
        } as DSLContext
    }

    private fun insertAccount(prefix: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, password_hash, name, status) VALUES (?, 'encoded', ?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "$prefix-${UUID.randomUUID()}@example.com",
                prefix,
            ),
        )

    private fun insertCompany(): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status, created_at, updated_at)
                VALUES ('CLIENT', 'Mate', ?, '대표', 'LEGACY', ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                UUID
                    .randomUUID()
                    .toString()
                    .filter(Char::isDigit)
                    .padEnd(10, '0')
                    .take(10),
                NOW,
                NOW,
            ),
        )

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        role: String,
        status: String,
    ) {
        val endedAt = if (status == "ACTIVE") null else NOW
        val endedBy = if (status == "ACTIVE") null else ownerId
        jdbc.update(
            """
            INSERT INTO company_memberships
                (account_id, company_id, role, status, joined_at, ended_at, ended_by_account_id, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            accountId,
            companyId,
            role,
            status,
            NOW.minusDays(1),
            endedAt,
            endedBy,
            NOW.minusDays(1),
            NOW,
        )
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2030-08-13T09:00:00+09:00")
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
