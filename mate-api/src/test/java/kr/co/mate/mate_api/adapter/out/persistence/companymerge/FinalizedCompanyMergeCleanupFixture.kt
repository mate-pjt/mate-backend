package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupClaim
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCommandPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.assertj.core.api.Assertions.assertThat
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

abstract class FinalizedCompanyMergeCleanupFixture {
    @Autowired protected lateinit var jdbc: JdbcTemplate

    @Autowired protected lateinit var memberships: CompanyMembershipPort

    @Autowired protected lateinit var finalizeCommands: CompanyMergeCommandPersistencePort

    @Autowired protected lateinit var fixtureTransactions: PlatformTransactionManager
    private var fixtureSequence = 0

    // 회사의 생성·수정 시각은 DB의 실제 현재 시각이 들어가므로, 기준 시각은 그보다 늦도록 실행할 때의 하루 뒤로 잡는다.
    protected val now: OffsetDateTime =
        OffsetDateTime
            .now(ZoneOffset.UTC)
            .truncatedTo(ChronoUnit.SECONDS)
            .plusDays(1)

    protected fun insertCase(
        decisions: List<String>,
        manualDecision: String,
    ): Fixture {
        val number = (4300000000L + ++fixtureSequence).toString()
        val targetCompanyId = insertCompany(number, "LEGACY")
        val sourceCompanyId = insertCompany(number, "UNVERIFIED")
        val targetRepresentativePositionId = insertPosition(targetCompanyId, "REPRESENTATIVE", "대표자")
        val targetCustomPositionId = insertPosition(targetCompanyId, "CUSTOM", "사원")
        val sourcePositionId = insertPosition(sourceCompanyId, "CUSTOM", "사원")
        val reviewerAccountId = insertAccount("${UUID.randomUUID()}@example.com")
        val reviewer =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    reviewerAccountId,
                    targetCompanyId,
                    targetCustomPositionId,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                    now,
                    now,
                ),
            )
        val sourceAccounts =
            decisions.indices.map { index ->
                val accountId = insertAccount("finalize-$fixtureSequence-source-$index@example.com")
                val membership =
                    memberships.insert(
                        CompanyMembershipInsertCommand(
                            accountId,
                            sourceCompanyId,
                            sourcePositionId,
                            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                            now,
                            now,
                        ),
                    )
                accountId to "finalize-$fixtureSequence-source-$index@example.com" to membership.id
            }
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at) VALUES ('$number','VERIFIED',?,?,?,?)",
            targetCompanyId,
            sourceCompanyId,
            now,
            now,
        )
        val firstSource = sourceAccounts.first()
        val caseId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_merge_cases(
                        business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                        initiator_membership_id,revision,decision_due_at,review_requested_by_account_id,
                        review_requested_by_membership_id,review_requested_at,manual_settings_decision,created_at,updated_at
                    ) VALUES ('$number','CROSS_COMPANY','REVIEW_PENDING',?,?,?,?,1,?,?,?,?,?,?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    targetCompanyId,
                    sourceCompanyId,
                    reviewerAccountId,
                    reviewer.id,
                    now.plusDays(7),
                    firstSource.first.first,
                    firstSource.second,
                    now,
                    manualDecision,
                    now,
                    now,
                ),
            )
        decisions.forEachIndexed { index, decision ->
            val source = sourceAccounts[index]
            val representative = decision == "APPROVED_REP"
            val approved = decision.startsWith("APPROVED")
            jdbc.update(
                """
                INSERT INTO company_merge_member_decisions(
                    case_id,verified_company_id,source_company_id,source_membership_id,source_account_id,
                    source_position_id,source_position_type,source_position_name,decision,target_representative,
                    target_position_name,permission_preset,decided_by_account_id,decided_at,created_at,updated_at
                ) VALUES (?,?,?,?,?,?,'CUSTOM','사원',?,?,?,?,?,?,?,?)
                """.trimIndent(),
                caseId,
                targetCompanyId,
                sourceCompanyId,
                source.second,
                source.first.first,
                sourcePositionId,
                if (approved) "APPROVED" else "REJECTED",
                representative.takeIf { approved },
                "사원".takeIf { approved && !representative },
                (if (representative) "ADMIN" else "VIEWER").takeIf { approved },
                reviewerAccountId,
                now,
                now,
                now,
            )
        }
        return Fixture(
            caseId,
            targetCompanyId,
            sourceCompanyId,
            reviewerAccountId,
            targetRepresentativePositionId,
            targetCustomPositionId,
            sourcePositionId,
            sourceAccounts.map { it.first },
        )
    }

    protected fun insertCompany(
        businessNumber: String,
        status: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) VALUES ('CONSTRUCTION','회사',?,?,?) RETURNING id",
                Long::class.java,
                businessNumber,
                "대표".takeUnless {
                    status ==
                        "UNVERIFIED"
                },
                status,
            ),
        )

    protected fun insertPosition(
        companyId: Long,
        type: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions(company_id,type,name) VALUES (?,?,?) RETURNING id",
                Long::class.java,
                companyId,
                type,
                name,
            ),
        )

    protected fun insertAccount(email: String): Long =
        requireNotNull(jdbc.queryForObject("INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id", Long::class.java, email))

    protected data class Fixture(
        val caseId: Long,
        val targetCompanyId: Long,
        val sourceCompanyId: Long,
        val reviewerAccountId: Long,
        val targetRepresentativePositionId: Long,
        val targetCustomPositionId: Long,
        val sourcePositionId: Long,
        val sourceAccounts: List<Pair<Long, String>>,
    )

    protected fun finalized(manualDecision: String = "SKIP"): Fixture {
        val f = insertCase(listOf("APPROVED_VIEWER"), manualDecision)
        assertThat(
            finalizeCommands.finalize(FinalizeCompanyMergePersistenceCommand(f.reviewerAccountId, f.targetCompanyId, f.caseId, 1, now)),
        ).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2))
        return f
    }

    protected fun processingClaim(f: Fixture): CompanyMergeCleanupClaim {
        val owner = UUID.randomUUID()
        val id = jdbc.queryForObject("SELECT id FROM company_merge_finalized_cleanup_jobs WHERE case_id=?", Long::class.java, f.caseId)!!
        jdbc.update(
            "UPDATE company_merge_finalized_cleanup_jobs SET state='PROCESSING',attempt_count=1,next_attempt_at=NULL,lease_owner=?,lease_until=?,last_started_at=?,updated_at=? WHERE id=?",
            owner,
            now.plusMinutes(5),
            now,
            now,
            id,
        )
        return CompanyMergeCleanupClaim(id, f.caseId, f.sourceCompanyId, owner, 1, now.plusMinutes(5))
    }

    protected fun insertDocument(
        companyId: Long?,
        accountId: Long,
    ): DocumentFixture {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val managedKey = "managed/company-documents/2026/09/$documentId/$versionId"
        val quarantineKey = "quarantine/company-documents/2026/09/$documentId/$versionId"
        val created = now.minusDays(40)
        val activated = created.plusMinutes(2)
        TransactionTemplate(fixtureTransactions).executeWithoutResult {
            jdbc.update(
                "INSERT INTO company_documents(id,document_type,owner_account_id,company_id,current_version_id,status,created_at,updated_at) VALUES (?,'BUSINESS_REGISTRATION',?,?,?,'ACTIVE',?,?)",
                documentId,
                accountId,
                companyId,
                versionId,
                created,
                activated,
            )
            jdbc.update(
                """
                INSERT INTO company_document_versions
                    (id,document_id,version_number,uploader_account_id,idempotency_key,status,
                    original_filename,declared_content_type,declared_size_bytes,sha256,
                    storage_bucket,storage_key,upload_url_issued_at,upload_url_expires_at,upload_session_expires_at,
                    confirmed_content_type,confirmed_size_bytes,storage_version_id,storage_encryption,storage_uploaded_at,upload_confirmed_at,
                    quarantine_storage_bucket,quarantine_storage_key,quarantine_storage_version_id,source_cleanup_pending,activated_at,created_at,updated_at)
                VALUES (?,?,1,?,?,'VERIFIED','document.pdf','application/pdf',1024,?,'private-bucket',?,?,?,?,'application/pdf',1024,
                    'managed-version','AES256',?,?,'private-bucket',?,'source-version',FALSE,?,?,?)
                """.trimIndent(),
                versionId,
                documentId,
                accountId,
                UUID.randomUUID(),
                "a".repeat(64),
                managedKey,
                created,
                created.plusMinutes(10),
                created.plusMinutes(30),
                created.plusSeconds(20),
                created.plusSeconds(20),
                quarantineKey,
                activated,
                created,
                activated,
            )
        }
        return DocumentFixture(documentId, versionId, managedKey, quarantineKey)
    }

    protected fun makeProcessing(document: DocumentFixture) {
        jdbc.update(
            "UPDATE company_documents SET status='DELETED',deleted_at=?,purge_after=?,purge_state='PROCESSING',purge_attempt_count=2,purge_lease_owner=?,purge_lease_until=?,purge_last_started_at=?,updated_at=? WHERE id=?",
            now.minusDays(31),
            now.minusDays(1),
            UUID.randomUUID(),
            now.plusMinutes(4),
            now.minusMinutes(1),
            now.minusMinutes(1),
            document.id,
        )
    }

    protected fun promotion(
        document: DocumentFixture,
        bucket: String = "private-bucket",
        key: String = document.managedKey,
    ) {
        val job = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_document_ocr_jobs(id,version_id,sha256,processing_generation,status,attempt_count,last_attempt_started_at,engine,engine_version,model_version,result_digest,processed_at,created_at,updated_at) VALUES (?,?,?,1,'SUCCEEDED',1,?,'paddleocr','3.2.0','PP-OCRv5',?,?,?,?)",
            job,
            document.versionId,
            "a".repeat(64),
            now.minusMinutes(2),
            "b".repeat(64),
            now.minusMinutes(1),
            now.minusMinutes(3),
            now.minusMinutes(1),
        )
        jdbc.update(
            "INSERT INTO company_document_managed_promotions(id,ocr_job_id,version_id,attempt_count,target_bucket,target_key,target_version_id,state,reconcile_after,created_at,updated_at) VALUES (?,?,?,1,?,?,'managed-version','COMMITTED',?,?,?)",
            UUID.randomUUID(),
            job,
            document.versionId,
            bucket,
            key,
            now.minusMinutes(1),
            now.minusMinutes(2),
            now.minusMinutes(1),
        )
    }

    protected fun rows(table: String): List<Map<String, Any?>> = jdbc.queryForList("SELECT * FROM $table t ORDER BY to_jsonb(t)::text")

    protected data class DocumentFixture(
        val id: UUID,
        val versionId: UUID,
        val managedKey: String,
        val quarantineKey: String,
    )
}
