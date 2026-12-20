package kr.co.mate.mate_api.adapter.out.persistence.testfixture

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord
import kr.co.mate.mate_api.application.port.out.companydocument.InitialCompanyDocumentSaveCommand
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureCompanyResetCommand
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureCompanyResetOutcome
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCertificateCatalog
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 실제 스키마의 순환 외래키에서 테스트 회사 데이터만 지워지고 계정·실제 회사는 남는지 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class TestFixtureCompanyResetPersistenceAdapterTest {
    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var uploadPort: CompanyDocumentUploadPersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE company_documents, business_identities, companies, accounts CASCADE")
    }

    @Test
    fun `테스트 번호 회사와 가짜 증명서 서류만 순환 참조째 지우고 계정과 실제 회사는 남긴다`() {
        val owner = insertAccount("owner")
        val admin = insertAccount("admin")
        val fixtureCompany = insertCompany(FIXTURE_NUMBER)
        val fixtureDocument = upload(owner, C01_SHA256)
        attach(fixtureDocument, fixtureCompany, owner)
        jdbc.insertCompanyMembershipFixture(admin, fixtureCompany, "ADMIN", "ACTIVE", NOW, owner)
        verifyCompany(fixtureCompany, fixtureDocument.versionId)
        startMerge(fixtureCompany, admin)
        val strayFixtureUpload = upload(admin, C14_SHA256)

        val realOwner = insertAccount("real")
        val realCompany = insertCompany(REAL_NUMBER)
        val realDocument = upload(realOwner, REAL_SHA256)
        attach(realDocument, realCompany, realOwner)
        verifyCompany(realCompany, realDocument.versionId)

        val first = reset()

        assertThat(first.deletedRowsByTable)
            .containsEntry("companies", 1)
            .containsEntry("business_identities", 1)
            .containsEntry("company_documents", 2)
            .containsEntry("company_memberships", 2)
            .containsEntry("company_merge_cases", 1)
            .doesNotContainKey("accounts")
        assertThat(count("SELECT count(*) FROM companies WHERE business_number = ?", FIXTURE_NUMBER)).isZero()
        val fixtureDocuments = arrayOf(fixtureDocument.documentId, strayFixtureUpload.documentId)
        assertThat(count("SELECT count(*) FROM company_documents WHERE id IN (?, ?)", *fixtureDocuments)).isZero()
        assertThat(count("SELECT count(*) FROM accounts")).isEqualTo(3)
        assertThat(count("SELECT count(*) FROM companies WHERE id = ? AND verification_status = 'VERIFIED'", realCompany)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM business_identities WHERE business_number = ?", REAL_NUMBER)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM company_memberships WHERE company_id = ?", realCompany)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM company_documents WHERE id = ?", realDocument.documentId)).isEqualTo(1)

        assertThat(reset().deletedRowsByTable).isEmpty()
    }

    @Test
    fun `실제 회사 서류에 가짜 증명서를 교체본으로 올려도 실제 회사와 서류는 지우지 않는다`() {
        val realOwner = insertAccount("real")
        val realCompany = insertCompany(REAL_NUMBER)
        val realDocument = upload(realOwner, REAL_SHA256)
        attach(realDocument, realCompany, realOwner)
        verifyCompany(realCompany, realDocument.versionId)
        addReplacementVersion(realDocument, C01_SHA256)

        assertThat(reset().deletedRowsByTable).isEmpty()
        assertThat(count("SELECT count(*) FROM companies WHERE id = ? AND verification_status = 'VERIFIED'", realCompany)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM business_identities WHERE business_number = ?", REAL_NUMBER)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM company_document_versions WHERE document_id = ?", realDocument.documentId)).isEqualTo(2)
    }

    private fun reset(): TestFixtureCompanyResetOutcome =
        requireNotNull(
            TransactionTemplate(transactionManager).execute {
                TestFixtureCompanyResetPersistenceAdapter(dsl).deleteAll(
                    TestFixtureCompanyResetCommand(setOf(FIXTURE_NUMBER), setOf(C01_SHA256, C14_SHA256)),
                )
            },
        )

    private fun upload(
        accountId: Long,
        sha256: String,
    ): CompanyDocumentUploadRecord {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        return uploadPort.createOrFind(
            InitialCompanyDocumentSaveCommand(
                documentId = documentId,
                versionId = versionId,
                uploaderAccountId = accountId,
                idempotencyKey = UUID.randomUUID(),
                upload = CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "document.pdf", "application/pdf", 1024, sha256),
                storageLocation = location(documentId, versionId),
                uploadUrlIssuedAt = NOW,
                uploadUrlExpiresAt = NOW.plusMinutes(10),
                uploadSessionExpiresAt = NOW.plusMinutes(30),
                createdAt = NOW,
            ),
        )
    }

    @Test
    fun `외래키를 따라 실제 사업자번호 회사에 닿으면 아무것도 지우지 않고 멈춘다`() {
        val owner = insertAccount("owner")
        val fixtureUpload = upload(owner, C01_SHA256)
        val realCompany = insertCompany(REAL_NUMBER)
        verifyCompany(realCompany, fixtureUpload.versionId)

        val error = assertThrows<IllegalStateException> { reset() }

        assertThat(error.message).contains("non-fixture rows of companies")

        assertThat(count("SELECT count(*) FROM companies WHERE id = ?", realCompany)).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM company_documents WHERE id = ?", fixtureUpload.documentId)).isEqualTo(1)
    }

    @Test
    fun `초기화가 서류 잠금을 기다리는 동안 실제 판본이 더해지면 그 서류는 지우지 않는다`() {
        val owner = insertAccount("owner")
        val fixtureUpload = upload(owner, C01_SHA256)
        val inserted = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val writer =
                executor.submit {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        // 판본을 더하면 외래키 검사 때문에 서류 행을 참조 잠금하고, 커밋 전까지 초기화의 서류 잠금을 막는다.
                        addReplacementVersion(fixtureUpload, REAL_SHA256)
                        inserted.countDown()
                        awaitResetBlockedOnLock()
                    }
                }
            assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue()

            val outcome = reset()
            writer.get(20, TimeUnit.SECONDS)

            assertThat(outcome.deletedRowsByTable).doesNotContainKey("company_documents")
            assertThat(count("SELECT count(*) FROM company_document_versions WHERE document_id = ?", fixtureUpload.documentId))
                .isEqualTo(2)
        } finally {
            executor.shutdownNow()
        }
    }

    /** 이 연결이 잡은 잠금 때문에 다른 연결이 기다리는 상태가 될 때까지 최대 10초 기다린다. 초기화가 서류 잠금에서 막힌 것을 확인한다. */
    private fun awaitResetBlockedOnLock() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            // 판본을 더한 이 연결이 막고 있는 다른 연결이 있는지 본다. 잠금 목록은 트랜잭션 안에서도 매번 새로 읽힌다.
            val waiting =
                count("SELECT count(*) FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid))")
            if (waiting > 0) return
            Thread.sleep(50)
        }
        error("Reset did not wait for the document lock")
    }

    /** 기존 판본을 복사해 해시만 바꾼 교체 후보 판본을 더한다. 교체 업로드 직후 승인 전 상태와 같다. */
    private fun addReplacementVersion(
        document: CompanyDocumentUploadRecord,
        sha256: String,
    ) {
        val versionId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_document_versions
            SELECT (jsonb_populate_record(NULL::company_document_versions, to_jsonb(v) || jsonb_build_object(
                'id', ?::text, 'version_number', v.version_number + 1, 'replaces_version_id', v.id,
                'sha256', ?::text, 'idempotency_key', gen_random_uuid(), 'storage_key', ?::text))).*
            FROM company_document_versions v WHERE v.id = ?
            """.trimIndent(),
            versionId,
            sha256,
            location(document.documentId, versionId).key,
            document.versionId,
        )
    }

    private fun location(
        documentId: UUID,
        versionId: UUID,
    ) = CompanyDocumentStorageLocation("private-bucket", "quarantine/company-documents/2026/12/$documentId/$versionId")

    private fun attach(
        document: CompanyDocumentUploadRecord,
        companyId: Long,
        ownerId: Long,
    ) {
        jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, document.documentId)
        jdbc.insertCompanyMembershipFixture(ownerId, companyId, "AGENT", "ACTIVE", NOW, ownerId)
    }

    private fun verifyCompany(
        companyId: Long,
        versionId: UUID,
    ) {
        jdbc.update(
            """
            UPDATE companies SET verification_status='VERIFIED', opening_date='2001-01-01',
                verified_at=now(), verified_by_document_version_id=? WHERE id=?
            """.trimIndent(),
            versionId,
            companyId,
        )
        jdbc.update(
            """
            INSERT INTO business_identities
                (business_number,status,verified_company_id,verified_document_version_id,verified_at,created_at,updated_at)
            SELECT business_number,'VERIFIED',id,verified_by_document_version_id,now(),now(),now() FROM companies WHERE id=?
            """.trimIndent(),
            companyId,
        )
    }

    private fun startMerge(
        companyId: Long,
        admin: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO company_merge_cases(
                business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                initiator_membership_id,revision,review_requested_by_account_id,review_requested_by_membership_id,
                review_requested_at,manual_settings_decision,created_at,updated_at
            )
            SELECT c.business_number,'IN_PLACE_MEMBER_REVIEW','REVIEW_PENDING',c.id,c.id,m.account_id,
                   m.id,1,m.account_id,m.id,now(),'NOT_APPLICABLE',now(),now()
            FROM companies c JOIN company_memberships m ON m.company_id=c.id WHERE c.id=? AND m.account_id=?
            """.trimIndent(),
            companyId,
            admin,
        )
    }

    private fun insertAccount(prefix: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, name, status) VALUES (?, ?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "$prefix-${UUID.randomUUID()}@example.com",
                prefix,
            ),
        )

    private fun insertCompany(businessNumber: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status, created_at, updated_at)
                VALUES ('CLIENT', 'Mate', ?, '대표', 'LEGACY', ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
                NOW,
                NOW,
            ),
        )

    private fun count(
        sql: String,
        vararg args: Any,
    ): Int = requireNotNull(jdbc.queryForObject(sql, Int::class.java, *args))

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-12-20T09:00:00+09:00")
        const val FIXTURE_NUMBER = "0000000015"
        const val REAL_NUMBER = "1234567891"
        const val REAL_SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val C01_SHA256 = requireNotNull(TestFixtureCertificateCatalog.findById("C01")).sha256
        val C14_SHA256 = requireNotNull(TestFixtureCertificateCatalog.findById("C14")).sha256
    }
}
