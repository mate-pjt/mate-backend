package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.IsolatedPostgresTestDatabase
import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.application.port.out.companydocument.BusinessRegistrationOcrResult
import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentOcrJobCommand
import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentPromotionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentManagedCleanup
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrCompletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDetectedDocumentKind
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExtractedDate
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExtractedField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExtractedTextField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFieldProvenance
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrJobClaim
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrRetryOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPromotionReconciliationOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentManagedCleanupCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentPromotionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentSourceCleanupCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FindCompanyDocumentProcessingCommand
import kr.co.mate.mate_api.application.port.out.companydocument.ManagedCompanyDocumentObject
import kr.co.mate.mate_api.application.port.out.companydocument.PrepareCompanyDocumentManagedPromotionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RecordCopiedCompanyDocumentManagedPromotionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RequestCompanyDocumentOcrRetryPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companydocument.ScheduleCompanyDocumentOcrRetryCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

class CompanyDocumentOcrJobPersistenceAdapterTest {
    private lateinit var database: IsolatedPostgresTestDatabase
    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var adapter: CompanyDocumentOcrJobPersistenceAdapter
    private lateinit var cleanupAdapter: CompanyDocumentObjectCleanupPersistenceAdapter
    private lateinit var processingAdapter: CompanyDocumentProcessingPersistenceAdapter
    private lateinit var ids: TestIds

    @BeforeEach
    fun setUp() {
        database = SharedPostgresTestServers.application.createDatabase()
        val dataSource = DriverManagerDataSource(database.jdbcUrl, database.username, database.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        adapter = CompanyDocumentOcrJobPersistenceAdapter(DSL.using(dataSource, SQLDialect.POSTGRES))
        cleanupAdapter = CompanyDocumentObjectCleanupPersistenceAdapter(DSL.using(dataSource, SQLDialect.POSTGRES))
        processingAdapter = CompanyDocumentProcessingPersistenceAdapter(DSL.using(dataSource, SQLDialect.POSTGRES))
        ids = insertPendingJob(TransactionTemplate(DataSourceTransactionManager(dataSource)))
    }

    @AfterEach
    fun tearDown() {
        database.close()
    }

    @Test
    fun `due job은 한 worker만 선점하고 5초 retry 뒤 두 번째 attempt로 이동한다`() {
        val first = claim(NOW, LEASE_ONE)

        assertThat(first?.attemptCount).isEqualTo(1)
        assertThat(claim(NOW.plusSeconds(1), LEASE_TWO)).isNull()
        assertThat(status("company_document_versions", ids.versionId)).isEqualTo("OCR_PROCESSING")
        assertThat(
            adapter.scheduleRetry(
                ScheduleCompanyDocumentOcrRetryCommand(
                    first!!.identity,
                    first.leaseOwner,
                    1,
                    CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE,
                    NOW.plusSeconds(2),
                    NOW.plusSeconds(7),
                ),
            ),
        ).isTrue()
        assertThat(claim(NOW.plusSeconds(6), LEASE_TWO)).isNull()

        val second = claim(NOW.plusSeconds(7), LEASE_TWO)

        assertThat(second?.attemptCount).isEqualTo(2)
        assertThat(second?.leaseOwner).isEqualTo(LEASE_TWO)
    }

    @Test
    fun `이전 managed 승격이 미해결이면 due retry를 claim하거나 attempt를 소모하지 않는다`() {
        val first = requireNotNull(claim(NOW, LEASE_ONE))
        successCommand(first, LEASE_ONE, NOW.plusSeconds(2))
        assertThat(
            adapter.scheduleRetry(
                ScheduleCompanyDocumentOcrRetryCommand(
                    first.identity,
                    first.leaseOwner,
                    1,
                    CompanyDocumentOcrFailureCategory.INTERNAL_ERROR,
                    NOW.plusSeconds(2),
                    NOW.plusSeconds(7),
                ),
            ),
        ).isTrue()

        assertThat(claim(NOW.plusSeconds(7), LEASE_TWO)).isNull()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT attempt_count FROM company_document_ocr_jobs WHERE id=?",
                Int::class.java,
                ids.jobId,
            ),
        ).isEqualTo(1)

        jdbcTemplate.update(
            "UPDATE company_document_managed_promotions SET state='CLEANED', updated_at=? WHERE id=?",
            NOW.plusSeconds(6),
            PROMOTION_ID,
        )
        assertThat(claim(NOW.plusSeconds(7), LEASE_TWO)?.attemptCount).isEqualTo(2)
    }

    @Test
    fun `만료 lease는 새 owner가 fence하고 이전 worker의 늦은 성공을 거부한다`() {
        val first = requireNotNull(claim(NOW, LEASE_ONE))
        val second = requireNotNull(claim(NOW.plusSeconds(46), LEASE_TWO))

        val late = adapter.completeSuccess(successCommand(first, LEASE_ONE, NOW.plusSeconds(47)))

        assertThat(second.attemptCount).isEqualTo(2)
        assertThat(late).isEqualTo(CompanyDocumentOcrCompletionOutcome.REJECTED)
        assertThat(status("company_document_ocr_jobs", ids.jobId)).isEqualTo("PROCESSING")
        assertThat(promotionState()).isEqualTo("COPIED")
    }

    @Test
    fun `현재 lease 성공은 result와 managed exact version을 원자적으로 저장하고 같은 digest 중복만 허용한다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        val command = successCommand(claim, LEASE_ONE, NOW.plusSeconds(2))

        assertThat(adapter.completeSuccess(command)).isEqualTo(CompanyDocumentOcrCompletionOutcome.APPLIED)
        assertThat(adapter.completeSuccess(command)).isEqualTo(CompanyDocumentOcrCompletionOutcome.ALREADY_APPLIED)
        assertThat(status("company_document_ocr_jobs", ids.jobId)).isEqualTo("SUCCEEDED")
        assertThat(status("company_document_versions", ids.versionId)).isEqualTo("VERIFICATION_PENDING")
        assertThat(promotionState()).isEqualTo("COMMITTED")
        assertThat(status("business_registration_verification_jobs", VERIFICATION_JOB_ID)).isEqualTo("PENDING")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT storage_key FROM company_document_versions WHERE id = ?",
                String::class.java,
                ids.versionId,
            ),
        ).startsWith("managed/company-documents/")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT business_number_normalized FROM business_registration_ocr_results WHERE version_id = ?",
                String::class.java,
                ids.versionId,
            ),
        ).isEqualTo("1000000009")
        assertThat(
            jdbcTemplate.queryForMap(
                """
                SELECT detected_document_kind, document_kind_confidence,
                       company_name_raw, company_name_normalized, company_name_confidence, company_name_provenance,
                       business_address_raw, business_address_normalized,
                       business_address_confidence, business_address_provenance,
                       issue_date, issue_date_confidence
                FROM business_registration_ocr_results WHERE version_id = ?
                """.trimIndent(),
                ids.versionId,
            ),
        ).containsEntry("detected_document_kind", "BUSINESS_REGISTRATION_CERTIFICATE")
            .containsEntry("document_kind_confidence", BigDecimal("0.9900"))
            .containsEntry("company_name_raw", "주식회사 테스트")
            .containsEntry("company_name_normalized", "주식회사 테스트")
            .containsEntry("company_name_confidence", BigDecimal("0.9750"))
            .containsEntry("company_name_provenance", "BUSINESS_REGISTRATION_CERTIFICATE_OCR")
            .containsEntry("business_address_raw", "서울특별시 중구 세종대로 110")
            .containsEntry("business_address_normalized", "서울특별시 중구 세종대로 110")
            .containsEntry("business_address_confidence", BigDecimal("0.9550"))
            .containsEntry("business_address_provenance", "BUSINESS_REGISTRATION_CERTIFICATE_OCR")
            .containsEntry("issue_date", java.sql.Date.valueOf(ISSUE_DATE))
            .containsEntry("issue_date_confidence", BigDecimal("0.9500"))

        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE business_registration_ocr_results SET company_name_confidence = NULL WHERE version_id = ?",
                ids.versionId,
            )
        }.isInstanceOf(DataAccessException::class.java)

        jdbcTemplate.update(
            """
            UPDATE business_registration_ocr_results
            SET company_name_raw = NULL, company_name_normalized = NULL,
                company_name_confidence = NULL, company_name_provenance = NULL,
                business_address_raw = NULL, business_address_normalized = NULL,
                business_address_confidence = NULL, business_address_provenance = NULL
            WHERE version_id = ?
            """.trimIndent(),
            ids.versionId,
        )
        assertThat(rowCount("business_registration_ocr_results", ids.versionId)).isEqualTo(1)

        jdbcTemplate.update(
            """
            UPDATE business_registration_ocr_results
            SET detected_document_kind = NULL, document_kind_confidence = NULL,
                issue_date = NULL, issue_date_confidence = NULL
            WHERE version_id = ?
            """.trimIndent(),
            ids.versionId,
        )
        assertThat(rowCount("business_registration_ocr_results", ids.versionId)).isEqualTo(1)
    }

    @Test
    fun `DB가 참조하지 않는 COPIED 승격은 별도 reconciliation lease로 CLEANED 상태를 확정한다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        successCommand(claim, LEASE_ONE, NOW.plusSeconds(2))
        val reconcileOwner = UUID.randomUUID()

        val reconciliation =
            requireNotNull(
                cleanupAdapter.claimNextPromotionReconciliation(
                    ClaimCompanyDocumentPromotionReconciliationCommand(
                        reconcileOwner,
                        NOW.plusMinutes(2),
                        NOW.plusMinutes(12),
                    ),
                ),
            )

        assertThat(reconciliation.referencedByVersion).isFalse()
        assertThat(reconciliation.targetVersionId?.value).isEqualTo("managed-version")
        assertThat(
            cleanupAdapter.completePromotionReconciliation(
                CompleteCompanyDocumentPromotionReconciliationCommand(
                    promotionId = reconciliation.promotionId,
                    leaseOwner = reconciliation.leaseOwner,
                    outcome = CompanyDocumentPromotionReconciliationOutcome.CLEANED,
                    completedAt = NOW.plusMinutes(3),
                    expectedPurgePassCount = 0,
                    unknownTargetPurge = false,
                ),
            ),
        ).isTrue()
        assertThat(promotionState()).isEqualTo("CLEANED")
    }

    @Test
    fun `같은 문서 version이어도 promotion별 고유 target의 다음 copy intent는 분리해 기록한다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        successCommand(claim, LEASE_ONE, NOW.plusSeconds(2))
        val nextPromotionId = UUID.randomUUID()

        assertThat(
            cleanupAdapter.prepare(
                PrepareCompanyDocumentManagedPromotionCommand(
                    UUID.randomUUID(),
                    claim.identity.jobId,
                    claim.identity.versionId,
                    2,
                    CompanyDocumentStorageLocation(
                        "private-bucket",
                        "managed/company-documents/2026/08/${ids.documentId}/${ids.versionId}/$nextPromotionId",
                    ),
                    NOW.plusMinutes(5),
                    NOW.plusMinutes(4),
                ),
            ),
        ).isTrue()
    }

    @Test
    fun `다른 promotion은 이미 예약된 managed target key를 재사용하지 못한다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        val target = preparePromotion(claim, reconcileAfter = NOW.plusMinutes(1))
        val duplicateTargetPromotionId = UUID.randomUUID()

        assertThat(
            cleanupAdapter.prepare(
                PrepareCompanyDocumentManagedPromotionCommand(
                    promotionId = duplicateTargetPromotionId,
                    ocrJobId = claim.identity.jobId,
                    versionId = claim.identity.versionId,
                    attemptCount = 2,
                    targetLocation = target,
                    reconcileAfter = NOW.plusMinutes(2),
                    preparedAt = NOW.plusMinutes(1),
                ),
            ),
        ).isFalse()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM company_document_managed_promotions WHERE target_bucket=? AND target_key=?",
                Long::class.java,
                target.bucket,
                target.key,
            ),
        ).isEqualTo(1L)
    }

    @Test
    fun `version 미상 PREPARED target은 간격을 둔 purge 두 번 뒤에만 CLEANED가 된다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        val location = preparePromotion(claim, reconcileAfter = NOW.plusMinutes(1))
        val firstOwner = UUID.randomUUID()
        val first =
            requireNotNull(
                cleanupAdapter.claimNextPromotionReconciliation(
                    ClaimCompanyDocumentPromotionReconciliationCommand(
                        firstOwner,
                        NOW.plusMinutes(1),
                        NOW.plusMinutes(11),
                    ),
                ),
            )

        assertThat(first.targetVersionId).isNull()
        assertThat(first.purgePassCount).isZero()
        assertThat(
            cleanupAdapter.completePromotionReconciliation(
                CompleteCompanyDocumentPromotionReconciliationCommand(
                    promotionId = first.promotionId,
                    leaseOwner = first.leaseOwner,
                    outcome = CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY,
                    completedAt = NOW.plusMinutes(2),
                    expectedPurgePassCount = 0,
                    unknownTargetPurge = true,
                    nextReconcileAt = NOW.plusMinutes(3),
                ),
            ),
        ).isTrue()
        assertThat(promotionState()).isEqualTo("PREPARED")
        assertThat(promotionPurgePassCount()).isEqualTo(1)
        assertThat(
            cleanupAdapter.claimNextPromotionReconciliation(
                ClaimCompanyDocumentPromotionReconciliationCommand(
                    UUID.randomUUID(),
                    NOW.plusMinutes(2).plusSeconds(59),
                    NOW.plusMinutes(12),
                ),
            ),
        ).isNull()

        val second =
            requireNotNull(
                cleanupAdapter.claimNextPromotionReconciliation(
                    ClaimCompanyDocumentPromotionReconciliationCommand(
                        UUID.randomUUID(),
                        NOW.plusMinutes(3),
                        NOW.plusMinutes(13),
                    ),
                ),
            )
        assertThat(second.targetLocation).isEqualTo(location)
        assertThat(second.purgePassCount).isEqualTo(1)
        assertThat(
            cleanupAdapter.completePromotionReconciliation(
                CompleteCompanyDocumentPromotionReconciliationCommand(
                    promotionId = second.promotionId,
                    leaseOwner = second.leaseOwner,
                    outcome = CompanyDocumentPromotionReconciliationOutcome.CLEANED,
                    completedAt = NOW.plusMinutes(4),
                    expectedPurgePassCount = 1,
                    unknownTargetPurge = true,
                ),
            ),
        ).isTrue()
        assertThat(promotionState()).isEqualTo("CLEANED")
        assertThat(promotionPurgePassCount()).isEqualTo(2)
    }

    @Test
    fun `RECONCILING 중 늦은 exact copy는 COPIED로 다시 열고 stale cleanup 완료를 fence한다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        val location = preparePromotion(claim, reconcileAfter = NOW.plusMinutes(1))
        val reconciliation =
            requireNotNull(
                cleanupAdapter.claimNextPromotionReconciliation(
                    ClaimCompanyDocumentPromotionReconciliationCommand(
                        UUID.randomUUID(),
                        NOW.plusMinutes(1),
                        NOW.plusMinutes(11),
                    ),
                ),
            )
        val managed =
            ManagedCompanyDocumentObject(
                location,
                requireNotNull(CompanyDocumentStorageVersionId.from("late-managed-version")),
                CompanyDocumentStorageEncryption.AES256,
                NOW.plusMinutes(2),
            )

        assertThat(
            cleanupAdapter.recordCopied(
                RecordCopiedCompanyDocumentManagedPromotionCommand(
                    PROMOTION_ID,
                    managed,
                    NOW.plusMinutes(2),
                ),
            ),
        ).isFalse()
        assertThat(promotionState()).isEqualTo("COPIED")
        assertThat(promotionPurgePassCount()).isZero()
        assertThat(promotionLeaseOwner()).isNull()
        assertThat(
            cleanupAdapter.completePromotionReconciliation(
                CompleteCompanyDocumentPromotionReconciliationCommand(
                    promotionId = reconciliation.promotionId,
                    leaseOwner = reconciliation.leaseOwner,
                    outcome = CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY,
                    completedAt = NOW.plusMinutes(3),
                    expectedPurgePassCount = 0,
                    unknownTargetPurge = true,
                    nextReconcileAt = NOW.plusMinutes(4),
                ),
            ),
        ).isFalse()
        assertThat(promotionState()).isEqualTo("COPIED")
    }

    @Test
    fun `cleanup 뒤 늦게 도착한 copy는 COPIED로 다시 열되 OCR 성공 확정은 허용하지 않는다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        val command = successCommand(claim, LEASE_ONE, NOW.plusSeconds(2))
        jdbcTemplate.update(
            "UPDATE company_document_managed_promotions SET state='CLEANED', updated_at=? WHERE id=?",
            NOW.plusMinutes(2),
            PROMOTION_ID,
        )

        assertThat(
            cleanupAdapter.recordCopied(
                RecordCopiedCompanyDocumentManagedPromotionCommand(
                    PROMOTION_ID,
                    command.managedObject,
                    NOW.plusMinutes(3),
                ),
            ),
        ).isFalse()
        assertThat(promotionState()).isEqualTo("COPIED")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT reconcile_after FROM company_document_managed_promotions WHERE id=?",
                OffsetDateTime::class.java,
                PROMOTION_ID,
            ),
        ).isEqualTo(NOW.plusMinutes(4))
    }

    @Test
    fun `보존기간 purge가 OCR job을 지우면 managed 승격 metadata도 cascade 삭제된다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        successCommand(claim, LEASE_ONE, NOW.plusSeconds(2))

        assertThat(rowCount("company_document_managed_promotions", ids.versionId)).isOne()
        jdbcTemplate.update("DELETE FROM company_document_ocr_jobs WHERE id=?", claim.identity.jobId)

        assertThat(rowCount("company_document_managed_promotions", ids.versionId)).isZero()
    }

    @Test
    fun `원본 cleanup은 pending의 정확한 저장 identity만 한 번 완료하고 완료 뒤에는 조회하지 않는다`() {
        assertThat(cleanupAdapter.findNextPendingSourceCleanup()).isNull()
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        assertThat(adapter.completeSuccess(successCommand(claim, LEASE_ONE, NOW.plusSeconds(2))))
            .isEqualTo(CompanyDocumentOcrCompletionOutcome.APPLIED)

        val cleanup = requireNotNull(cleanupAdapter.findNextPendingSourceCleanup())
        val location =
            CompanyDocumentStorageLocation(
                "private-bucket",
                "quarantine/company-documents/2026/08/${ids.documentId}/${ids.versionId}",
            )
        val version = requireNotNull(CompanyDocumentStorageVersionId.from("source-version"))
        assertThat(cleanup.documentId).isEqualTo(ids.documentId)
        assertThat(cleanup.versionId).isEqualTo(ids.versionId)
        assertThat(cleanup.storageLocation).isEqualTo(location)
        assertThat(cleanup.storageVersionId).isEqualTo(version)

        val staleCommands =
            listOf(
                CompleteCompanyDocumentSourceCleanupCommand(UUID.randomUUID(), location, version),
                CompleteCompanyDocumentSourceCleanupCommand(
                    ids.versionId,
                    CompanyDocumentStorageLocation("stale-bucket", location.key),
                    version,
                ),
                CompleteCompanyDocumentSourceCleanupCommand(
                    ids.versionId,
                    CompanyDocumentStorageLocation(location.bucket, "quarantine/company-documents/stale"),
                    version,
                ),
                CompleteCompanyDocumentSourceCleanupCommand(
                    ids.versionId,
                    location,
                    requireNotNull(CompanyDocumentStorageVersionId.from("stale-source-version")),
                ),
            )
        staleCommands.forEach { stale ->
            assertThat(cleanupAdapter.completeSourceCleanup(stale)).isFalse()
            assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT source_cleanup_pending FROM company_document_versions WHERE id=?",
                    Boolean::class.java,
                    ids.versionId,
                ),
            ).isTrue()
            assertThat(cleanupAdapter.findNextPendingSourceCleanup()?.versionId).isEqualTo(ids.versionId)
        }

        val exact = CompleteCompanyDocumentSourceCleanupCommand(ids.versionId, location, version)
        assertThat(cleanupAdapter.completeSourceCleanup(exact)).isTrue()
        assertThat(cleanupAdapter.completeSourceCleanup(exact)).isFalse()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT source_cleanup_pending FROM company_document_versions WHERE id=?",
                Boolean::class.java,
                ids.versionId,
            ),
        ).isFalse()
        assertThat(cleanupAdapter.findNextPendingSourceCleanup()).isNull()
    }

    @Test
    fun `검증 거절 pending은 managed exact identity를 조회하고 동일 identity만 CAS로 해제한다`() {
        val expected = makeManagedCleanupPending()

        val cleanup = requireNotNull(cleanupAdapter.findNextPendingManagedCleanup())

        assertThat(cleanup.versionId).isEqualTo(expected.versionId)
        assertThat(cleanup.storageLocation).isEqualTo(expected.storageLocation)
        assertThat(cleanup.storageVersionId).isEqualTo(expected.storageVersionId)
        assertThat(cleanup.toString())
            .doesNotContain(expected.versionId.toString())
            .doesNotContain(expected.storageLocation.bucket)
            .doesNotContain(expected.storageLocation.key)
            .doesNotContain(expected.storageVersionId.value)

        val stale =
            CompleteCompanyDocumentManagedCleanupCommand(
                cleanup.versionId,
                cleanup.storageLocation,
                requireNotNull(CompanyDocumentStorageVersionId.from("stale-managed-version")),
            )
        assertThat(cleanupAdapter.completeManagedCleanup(stale)).isFalse()
        assertThat(
            cleanupAdapter.completeManagedCleanup(
                CompleteCompanyDocumentManagedCleanupCommand(
                    UUID.randomUUID(),
                    cleanup.storageLocation,
                    cleanup.storageVersionId,
                ),
            ),
        ).isFalse()
        assertThat(
            cleanupAdapter.completeManagedCleanup(
                CompleteCompanyDocumentManagedCleanupCommand(
                    cleanup.versionId,
                    CompanyDocumentStorageLocation("stale-bucket", cleanup.storageLocation.key),
                    cleanup.storageVersionId,
                ),
            ),
        ).isFalse()
        assertThat(
            cleanupAdapter.completeManagedCleanup(
                CompleteCompanyDocumentManagedCleanupCommand(
                    cleanup.versionId,
                    CompanyDocumentStorageLocation(
                        cleanup.storageLocation.bucket,
                        "managed/company-documents/stale",
                    ),
                    cleanup.storageVersionId,
                ),
            ),
        ).isFalse()
        assertThat(managedCleanupPending()).isTrue()

        val exact =
            CompleteCompanyDocumentManagedCleanupCommand(
                cleanup.versionId,
                cleanup.storageLocation,
                cleanup.storageVersionId,
            )
        assertThat(exact.toString())
            .doesNotContain(cleanup.versionId.toString())
            .doesNotContain(cleanup.storageLocation.bucket)
            .doesNotContain(cleanup.storageLocation.key)
            .doesNotContain(cleanup.storageVersionId.value)
        assertThat(cleanupAdapter.completeManagedCleanup(exact)).isTrue()
        assertThat(cleanupAdapter.completeManagedCleanup(exact)).isFalse()
        assertThat(managedCleanupPending()).isFalse()
    }

    @Test
    fun `검증 거절이 아니거나 cleanup pending이 false인 version은 선택하지 않는다`() {
        assertThat(cleanupAdapter.findNextPendingManagedCleanup()).isNull()

        makeManagedCleanupPending(pending = false)

        assertThat(cleanupAdapter.findNextPendingManagedCleanup()).isNull()
    }

    @Test
    fun `교체 candidate job을 claim하고 포인터가 해제된 뒤 도착한 성공은 거부한다`() {
        makePendingVersionCandidate("1000000009")
        val candidateClaim = requireNotNull(claim(NOW, LEASE_ONE))

        assertThat(candidateClaim.expectedBusinessNumber).isEqualTo("1000000009")
        assertThat(candidateClaim.toString()).doesNotContain("1000000009")
        jdbcTemplate.update(
            "UPDATE company_documents SET replacement_candidate_version_id=NULL WHERE id=?",
            ids.documentId,
        )

        assertThat(adapter.completeSuccess(successCommand(candidateClaim, LEASE_ONE, NOW.plusSeconds(2))))
            .isEqualTo(CompanyDocumentOcrCompletionOutcome.REJECTED)
        assertThat(status("company_document_ocr_jobs", ids.jobId)).isEqualTo("PROCESSING")
        assertThat(rowCount("business_registration_ocr_results", ids.versionId)).isZero()
        assertThat(rowCount("business_registration_verification_jobs", ids.versionId)).isZero()
    }

    @Test
    fun `claim 뒤 문서가 soft delete되면 늦은 OCR 성공은 결과를 남기지 않고 거부된다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        val deletedAt = NOW.plusMinutes(1)
        jdbcTemplate.update(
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
            ids.documentId,
        )

        assertThat(adapter.completeSuccess(successCommand(claim, LEASE_ONE, deletedAt.plusSeconds(1))))
            .isEqualTo(CompanyDocumentOcrCompletionOutcome.REJECTED)
        assertThat(rowCount("business_registration_ocr_results", ids.versionId)).isZero()
        assertThat(rowCount("business_registration_verification_jobs", ids.versionId)).isZero()
    }

    @Test
    fun `귀속 회사와 일치하는 candidate 성공은 current를 유지하고 검증 job을 만든다`() {
        val currentVersionId = makePendingVersionCandidate("1000000009")
        val candidateClaim = requireNotNull(claim(NOW, LEASE_ONE))

        assertThat(adapter.completeSuccess(successCommand(candidateClaim, LEASE_ONE, NOW.plusSeconds(2))))
            .isEqualTo(CompanyDocumentOcrCompletionOutcome.APPLIED)

        assertThat(documentPointer("current_version_id")).isEqualTo(currentVersionId)
        assertThat(documentPointer("replacement_candidate_version_id")).isEqualTo(ids.versionId)
        assertThat(status("company_document_versions", ids.versionId)).isEqualTo("VERIFICATION_PENDING")
        assertThat(rowCount("business_registration_ocr_results", ids.versionId)).isEqualTo(1)
        assertThat(rowCount("business_registration_verification_jobs", ids.versionId)).isEqualTo(1)
    }

    @Test
    fun `persistence 성공 transaction도 회사 사업자번호가 다른 candidate 결과를 거부한다`() {
        makePendingVersionCandidate("1234567891")
        val candidateClaim = requireNotNull(claim(NOW, LEASE_ONE))

        assertThat(adapter.completeSuccess(successCommand(candidateClaim, LEASE_ONE, NOW.plusSeconds(2))))
            .isEqualTo(CompanyDocumentOcrCompletionOutcome.REJECTED)

        assertThat(status("company_document_ocr_jobs", ids.jobId)).isEqualTo("PROCESSING")
        assertThat(status("company_document_versions", ids.versionId)).isEqualTo("OCR_PROCESSING")
        assertThat(rowCount("business_registration_ocr_results", ids.versionId)).isZero()
        assertThat(rowCount("business_registration_verification_jobs", ids.versionId)).isZero()
    }

    @Test
    fun `귀속 회사 일반 member와 uploader는 metadata만 보고 문서관리 leaf만 OCR fields를 본다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        assertThat(adapter.completeSuccess(successCommand(claim, LEASE_ONE, NOW.plusSeconds(2))))
            .isEqualTo(CompanyDocumentOcrCompletionOutcome.APPLIED)
        val companyId = insertCompany()
        val viewerId = insertAccount("viewer")
        val adminId = insertAccount("admin")
        jdbcTemplate.update("UPDATE company_documents SET company_id = ? WHERE id = ?", companyId, ids.documentId)
        insertMembership(ids.accountId, companyId, "AGENT")
        insertMembership(viewerId, companyId, "VIEWER")
        insertMembership(adminId, companyId, "ADMIN")

        val viewer = processingAdapter.findCurrentProcessing(FindCompanyDocumentProcessingCommand(viewerId, ids.documentId))
        val admin = processingAdapter.findCurrentProcessing(FindCompanyDocumentProcessingCommand(adminId, ids.documentId))
        val uploader = processingAdapter.findCurrentProcessing(FindCompanyDocumentProcessingCommand(ids.accountId, ids.documentId))

        assertThat(viewer?.filename).isEqualTo("document.pdf")
        assertThat(viewer?.contentType).isEqualTo("application/pdf")
        assertThat(viewer?.pageCount).isEqualTo(1)
        assertThat(viewer?.extractedFields).isNull()
        assertThat(viewer?.proposalId).isNull()
        assertThat(admin?.extractedFields?.businessNumber).isEqualTo("1000000009")
        assertThat(admin?.extractedFields?.companyName).isEqualTo("주식회사 테스트")
        assertThat(admin?.extractedFields?.businessAddress).isEqualTo("서울특별시 중구 세종대로 110")
        assertThat(uploader?.extractedFields).isNull()
    }

    @Test
    fun `legacy OCR 성공 row의 증명서 회사 기본정보가 없으면 fields 묶음을 노출하지 않는다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        assertThat(adapter.completeSuccess(successCommand(claim, LEASE_ONE, NOW.plusSeconds(2))))
            .isEqualTo(CompanyDocumentOcrCompletionOutcome.APPLIED)
        jdbcTemplate.update(
            """
            UPDATE business_registration_ocr_results
            SET company_name_raw = NULL, company_name_normalized = NULL,
                company_name_confidence = NULL, company_name_provenance = NULL,
                business_address_raw = NULL, business_address_normalized = NULL,
                business_address_confidence = NULL, business_address_provenance = NULL
            WHERE version_id = ?
            """.trimIndent(),
            ids.versionId,
        )

        val snapshot =
            processingAdapter.findCurrentProcessing(
                FindCompanyDocumentProcessingCommand(ids.accountId, ids.documentId),
            )

        assertThat(snapshot?.status).isEqualTo(CompanyDocumentVersionStatus.VERIFICATION_PENDING)
        assertThat(snapshot?.canViewOriginal).isTrue()
        assertThat(snapshot?.extractedFields).isNull()
    }

    @Test
    fun `replacement candidate polling은 후보를 우선하고 후보 기준으로 민감 권한을 계산한다`() {
        val currentVersionId = makePendingVersionCandidate("1000000009")
        val candidateClaim = requireNotNull(claim(NOW, LEASE_ONE))
        assertThat(adapter.completeSuccess(successCommand(candidateClaim, LEASE_ONE, NOW.plusSeconds(2))))
            .isEqualTo(CompanyDocumentOcrCompletionOutcome.APPLIED)

        val companyId = documentCompanyId()
        val viewerId = insertAccount("candidate-viewer")
        val adminId = insertAccount("candidate-admin")
        val oldCurrentUploaderId = insertAccount("old-current-uploader")
        val leftId = insertAccount("candidate-left")
        val outsiderId = insertAccount("candidate-outsider")
        jdbcTemplate.update(
            "UPDATE company_document_versions SET uploader_account_id=? WHERE id=?",
            oldCurrentUploaderId,
            currentVersionId,
        )
        insertMembership(viewerId, companyId, "VIEWER")
        insertMembership(adminId, companyId, "ADMIN")
        insertMembership(oldCurrentUploaderId, companyId, "AGENT")
        insertMembership(leftId, companyId, "ADMIN", "LEFT")

        val viewer = processingAdapter.findCurrentProcessing(FindCompanyDocumentProcessingCommand(viewerId, ids.documentId))
        val admin = processingAdapter.findCurrentProcessing(FindCompanyDocumentProcessingCommand(adminId, ids.documentId))
        val candidateUploader =
            processingAdapter.findCurrentProcessing(FindCompanyDocumentProcessingCommand(ids.accountId, ids.documentId))
        val oldCurrentUploader =
            processingAdapter.findCurrentProcessing(FindCompanyDocumentProcessingCommand(oldCurrentUploaderId, ids.documentId))

        assertThat(viewer?.versionId).isEqualTo(ids.versionId)
        assertThat(viewer?.current).isFalse()
        assertThat(viewer?.filename).isEqualTo("document.pdf")
        assertThat(viewer?.extractedFields).isNull()
        assertThat(viewer?.proposalId).isNull()
        assertThat(viewer?.canViewOriginal).isFalse()
        assertThat(admin?.versionId).isEqualTo(ids.versionId)
        assertThat(admin?.current).isFalse()
        assertThat(admin?.extractedFields?.businessNumber).isEqualTo("1000000009")
        assertThat(candidateUploader?.extractedFields).isNull()
        assertThat(candidateUploader?.canViewOriginal).isFalse()
        assertThat(oldCurrentUploader?.versionId).isEqualTo(ids.versionId)
        assertThat(oldCurrentUploader?.extractedFields).isNull()
        assertThat(oldCurrentUploader?.canViewOriginal).isFalse()
        assertThat(processingAdapter.findCurrentProcessing(FindCompanyDocumentProcessingCommand(leftId, ids.documentId)))
            .isNull()
        assertThat(processingAdapter.findCurrentProcessing(FindCompanyDocumentProcessingCommand(outsiderId, ids.documentId)))
            .isNull()
    }

    @Test
    fun `회사 귀속 candidate 수동 재시도는 일반 member와 old current uploader를 숨기고 ADMIN만 허용한다`() {
        val currentVersionId = makePendingVersionCandidate("1000000009")
        val companyId = documentCompanyId()
        val viewerId = insertAccount("retry-viewer")
        val adminId = insertAccount("retry-admin")
        val oldCurrentUploaderId = insertAccount("retry-old-current")
        val leftId = insertAccount("retry-left")
        val outsiderId = insertAccount("retry-outsider")
        jdbcTemplate.update(
            "UPDATE company_document_versions SET uploader_account_id=? WHERE id=?",
            oldCurrentUploaderId,
            currentVersionId,
        )
        insertMembership(viewerId, companyId, "VIEWER")
        insertMembership(adminId, companyId, "ADMIN")
        insertMembership(oldCurrentUploaderId, companyId, "AGENT")
        insertMembership(leftId, companyId, "ADMIN", "LEFT")
        exhaustRetryableJob()

        listOf(viewerId, oldCurrentUploaderId, leftId, outsiderId).forEach { accountId ->
            val denied =
                processingAdapter.requestManualRetry(
                    RequestCompanyDocumentOcrRetryPersistenceCommand(
                        accountId,
                        ids.documentId,
                        ids.versionId,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        NOW.plusSeconds(35),
                    ),
                )
            assertThat(denied).isEqualTo(CompanyDocumentOcrRetryOutcome.NotFound)
        }

        val accepted =
            processingAdapter.requestManualRetry(
                RequestCompanyDocumentOcrRetryPersistenceCommand(
                    adminId,
                    ids.documentId,
                    ids.versionId,
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    NOW.plusSeconds(35),
                ),
            )

        assertThat(accepted).isInstanceOf(CompanyDocumentOcrRetryOutcome.Accepted::class.java)
        val acceptedSnapshot = (accepted as CompanyDocumentOcrRetryOutcome.Accepted).snapshot
        assertThat(acceptedSnapshot.versionId).isEqualTo(ids.versionId)
        assertThat(acceptedSnapshot.current).isFalse()
    }

    @Test
    fun `회사 귀속 candidate uploader도 문서관리 leaf 없이는 자기 후보를 재시도하지 못한다`() {
        makePendingVersionCandidate("1000000009")
        exhaustRetryableJob()

        val accepted =
            processingAdapter.requestManualRetry(
                RequestCompanyDocumentOcrRetryPersistenceCommand(
                    ids.accountId,
                    ids.documentId,
                    ids.versionId,
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    NOW.plusSeconds(35),
                ),
            )

        assertThat(accepted).isEqualTo(CompanyDocumentOcrRetryOutcome.NotFound)
    }

    @Test
    fun `candidate pointer 해제 뒤 과거 수동 재시도 key는 거부하고 polling은 current로 복귀한다`() {
        val currentVersionId = makePendingVersionCandidate("1000000009")
        jdbcTemplate.update(
            """
            INSERT INTO company_membership_permissions (membership_id, permission_code, created_at)
            SELECT id, ?, ? FROM company_memberships WHERE account_id=? AND company_id=?
            """.trimIndent(),
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
            NOW,
            ids.accountId,
            documentCompanyId(),
        )
        exhaustRetryableJob()
        val key = UUID.randomUUID()
        val command =
            RequestCompanyDocumentOcrRetryPersistenceCommand(
                ids.accountId,
                ids.documentId,
                ids.versionId,
                key,
                UUID.randomUUID(),
                NOW.plusSeconds(35),
            )
        assertThat(processingAdapter.requestManualRetry(command))
            .isInstanceOf(CompanyDocumentOcrRetryOutcome.Accepted::class.java)
        jdbcTemplate.update(
            "UPDATE company_documents SET replacement_candidate_version_id=NULL WHERE id=?",
            ids.documentId,
        )

        val staleReplay = processingAdapter.requestManualRetry(command.copy(jobId = UUID.randomUUID()))
        val current =
            processingAdapter.findCurrentProcessing(
                FindCompanyDocumentProcessingCommand(ids.accountId, ids.documentId),
            )

        assertThat(staleReplay).isEqualTo(CompanyDocumentOcrRetryOutcome.NotFound)
        assertThat(current?.versionId).isEqualTo(currentVersionId)
        assertThat(current?.current).isTrue()
    }

    @Test
    fun `발급일 영구 실패는 REUPLOAD_REQUIRED로 전이하고 잘못된 lease CAS는 거부한다`() {
        val claim = requireNotNull(claim(NOW, LEASE_ONE))
        val wrongLease =
            FailCompanyDocumentOcrCommand(
                claim.identity,
                LEASE_TWO,
                1,
                CompanyDocumentOcrFailureCategory.ISSUE_DATE_EXPIRED,
                NOW.plusSeconds(2),
            )
        assertThat(adapter.markFailed(wrongLease)).isFalse()

        assertThat(
            adapter.markFailed(
                FailCompanyDocumentOcrCommand(
                    claim.identity,
                    LEASE_ONE,
                    1,
                    CompanyDocumentOcrFailureCategory.ISSUE_DATE_EXPIRED,
                    NOW.plusSeconds(2),
                ),
            ),
        ).isTrue()
        assertThat(status("company_document_versions", ids.versionId)).isEqualTo("REUPLOAD_REQUIRED")
        assertThat(status("company_document_ocr_jobs", ids.jobId)).isEqualTo("FAILED")
    }

    @Test
    fun `자동 재시도 소진 뒤 owner의 수동 요청은 새 generation을 한 번만 만들고 polling한다`() {
        exhaustRetryableJob()
        val key = UUID.randomUUID()
        val command =
            RequestCompanyDocumentOcrRetryPersistenceCommand(
                ids.accountId,
                ids.documentId,
                ids.versionId,
                key,
                UUID.randomUUID(),
                NOW.plusSeconds(35),
            )

        val first = processingAdapter.requestManualRetry(command)
        val replay = processingAdapter.requestManualRetry(command.copy(jobId = UUID.randomUUID()))
        val snapshot =
            processingAdapter.findCurrentProcessing(
                FindCompanyDocumentProcessingCommand(ids.accountId, ids.documentId),
            )

        assertThat(first).isInstanceOf(CompanyDocumentOcrRetryOutcome.Accepted::class.java)
        assertThat((first as CompanyDocumentOcrRetryOutcome.Accepted).replayed).isFalse()
        assertThat(replay).isInstanceOf(CompanyDocumentOcrRetryOutcome.Accepted::class.java)
        assertThat((replay as CompanyDocumentOcrRetryOutcome.Accepted).replayed).isTrue()
        assertThat(snapshot?.status?.name).isEqualTo("OCR_PENDING")
        assertThat(snapshot?.failureCode).isNull()
        assertThat(snapshot?.retryExpiresAt).isNull()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM company_document_ocr_jobs WHERE version_id = ?",
                Long::class.java,
                ids.versionId,
            ),
        ).isEqualTo(2L)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT max(processing_generation) FROM company_document_ocr_jobs WHERE version_id = ?",
                Int::class.java,
                ids.versionId,
            ),
        ).isEqualTo(2)
    }

    @Test
    fun `OCR_FAILED 24시간이 지나면 같은 object 수동 재시도를 만들지 않는다`() {
        exhaustRetryableJob()

        val outcome =
            processingAdapter.requestManualRetry(
                RequestCompanyDocumentOcrRetryPersistenceCommand(
                    ids.accountId,
                    ids.documentId,
                    ids.versionId,
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    NOW.plusHours(25),
                ),
            )

        assertThat(outcome).isEqualTo(CompanyDocumentOcrRetryOutcome.Expired)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM company_document_ocr_jobs WHERE version_id = ?",
                Long::class.java,
                ids.versionId,
            ),
        ).isEqualTo(1L)
    }

    private fun exhaustRetryableJob() {
        val first = requireNotNull(claim(NOW, LEASE_ONE))
        assertThat(
            adapter.scheduleRetry(
                ScheduleCompanyDocumentOcrRetryCommand(
                    first.identity,
                    first.leaseOwner,
                    1,
                    CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE,
                    NOW.plusSeconds(1),
                    NOW.plusSeconds(6),
                ),
            ),
        ).isTrue()
        val second = requireNotNull(claim(NOW.plusSeconds(6), LEASE_TWO))
        assertThat(
            adapter.scheduleRetry(
                ScheduleCompanyDocumentOcrRetryCommand(
                    second.identity,
                    second.leaseOwner,
                    2,
                    CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE,
                    NOW.plusSeconds(7),
                    NOW.plusSeconds(17),
                ),
            ),
        ).isTrue()
        val third = requireNotNull(claim(NOW.plusSeconds(17), LEASE_ONE))
        assertThat(
            adapter.scheduleRetry(
                ScheduleCompanyDocumentOcrRetryCommand(
                    third.identity,
                    third.leaseOwner,
                    3,
                    CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE,
                    NOW.plusSeconds(18),
                    NOW.plusSeconds(33),
                ),
            ),
        ).isTrue()
        val fourth = requireNotNull(claim(NOW.plusSeconds(33), LEASE_TWO))
        assertThat(
            adapter.markFailed(
                FailCompanyDocumentOcrCommand(
                    fourth.identity,
                    fourth.leaseOwner,
                    4,
                    CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE,
                    NOW.plusSeconds(34),
                ),
            ),
        ).isTrue()
    }

    private fun claim(
        claimedAt: OffsetDateTime,
        leaseOwner: UUID,
    ): CompanyDocumentOcrJobClaim? = adapter.claimNext(ClaimCompanyDocumentOcrJobCommand(leaseOwner, claimedAt, claimedAt.plusSeconds(45)))

    private fun successCommand(
        claim: CompanyDocumentOcrJobClaim,
        leaseOwner: UUID,
        completedAt: OffsetDateTime,
    ): CompleteCompanyDocumentOcrCommand {
        val managedLocation =
            CompanyDocumentStorageLocation(
                "private-bucket",
                "managed/company-documents/2026/08/${ids.documentId}/${ids.versionId}/$PROMOTION_ID",
            )
        jdbcTemplate.update(
            """
            INSERT INTO company_document_managed_promotions(
                id, ocr_job_id, version_id, attempt_count, target_bucket, target_key,
                target_version_id, state, reconcile_after, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, 'managed-version', 'COPIED', ?, ?, ?)
            ON CONFLICT (ocr_job_id, attempt_count) DO NOTHING
            """.trimIndent(),
            PROMOTION_ID,
            claim.identity.jobId,
            claim.identity.versionId,
            claim.attemptCount,
            managedLocation.bucket,
            managedLocation.key,
            completedAt.plusMinutes(1),
            completedAt,
            completedAt,
        )
        return CompleteCompanyDocumentOcrCommand(
            claim.identity,
            leaseOwner,
            claim.attemptCount,
            RESULT_ID,
            VERIFICATION_JOB_ID,
            PROMOTION_ID,
            BusinessRegistrationOcrResult(
                CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CERTIFICATE,
                BigDecimal("0.9900"),
                CompanyDocumentOcrExtractedField("1000000009", BigDecimal("0.9800")),
                CompanyDocumentOcrExtractedTextField(
                    "주식회사 테스트",
                    "주식회사 테스트",
                    BigDecimal("0.9750"),
                    CompanyDocumentOcrFieldProvenance.BUSINESS_REGISTRATION_CERTIFICATE_OCR,
                ),
                CompanyDocumentOcrExtractedField("테스트", BigDecimal("0.9700")),
                CompanyDocumentOcrExtractedField("20260813", BigDecimal("0.9600")),
                CompanyDocumentOcrExtractedTextField(
                    "서울특별시 중구 세종대로 110",
                    "서울특별시 중구 세종대로 110",
                    BigDecimal("0.9550"),
                    CompanyDocumentOcrFieldProvenance.BUSINESS_REGISTRATION_CERTIFICATE_OCR,
                ),
                CompanyDocumentOcrExtractedDate(ISSUE_DATE, BigDecimal("0.9500")),
                "application/pdf",
                1,
                "paddleocr",
                "3.7.0",
                "PP-OCRv5:korean",
                7312,
                RESULT_DIGEST,
                completedAt,
            ),
            ManagedCompanyDocumentObject(
                managedLocation,
                requireNotNull(CompanyDocumentStorageVersionId.from("managed-version")),
                CompanyDocumentStorageEncryption.AES256,
                completedAt,
            ),
            completedAt,
        )
    }

    private fun preparePromotion(
        claim: CompanyDocumentOcrJobClaim,
        reconcileAfter: OffsetDateTime,
    ): CompanyDocumentStorageLocation {
        val location =
            CompanyDocumentStorageLocation(
                "private-bucket",
                "managed/company-documents/2026/08/${ids.documentId}/${ids.versionId}/$PROMOTION_ID",
            )
        assertThat(
            cleanupAdapter.prepare(
                PrepareCompanyDocumentManagedPromotionCommand(
                    promotionId = PROMOTION_ID,
                    ocrJobId = claim.identity.jobId,
                    versionId = claim.identity.versionId,
                    attemptCount = claim.attemptCount,
                    targetLocation = location,
                    reconcileAfter = reconcileAfter,
                    preparedAt = NOW,
                ),
            ),
        ).isTrue()
        return location
    }

    private fun makeManagedCleanupPending(pending: Boolean = true): CompanyDocumentManagedCleanup {
        val location =
            CompanyDocumentStorageLocation(
                "private-bucket",
                "managed/company-documents/2026/08/${ids.documentId}/${ids.versionId}",
            )
        val storageVersionId = requireNotNull(CompanyDocumentStorageVersionId.from("rejected-managed-version"))
        jdbcTemplate.update(
            """
            UPDATE company_document_versions
            SET status='VERIFICATION_REJECTED', storage_bucket=?, storage_key=?, storage_version_id=?,
                failure_code='NTS_AUTHENTICITY_MISMATCH', managed_cleanup_pending=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            location.bucket,
            location.key,
            storageVersionId.value,
            pending,
            NOW.plusSeconds(10),
            ids.versionId,
        )
        return CompanyDocumentManagedCleanup(ids.versionId, location, storageVersionId)
    }

    private fun managedCleanupPending(): Boolean =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT managed_cleanup_pending FROM company_document_versions WHERE id=?",
                Boolean::class.java,
                ids.versionId,
            ),
        )

    private fun insertPendingJob(transactionTemplate: TransactionTemplate): TestIds {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val jobId = UUID.randomUUID()
        val accountId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                    Long::class.java,
                    "ocr-${UUID.randomUUID()}@example.com",
                ),
            )
        val ids = TestIds(accountId, documentId, versionId, jobId)
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update(
                """
                INSERT INTO company_documents
                    (id, document_type, owner_account_id, current_version_id, status, created_at, updated_at)
                VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, 'ACTIVE', ?, ?)
                """.trimIndent(),
                ids.documentId,
                accountId,
                ids.versionId,
                NOW,
                NOW,
            )
            jdbcTemplate.update(
                """
                INSERT INTO company_document_versions
                    (id, document_id, version_number, uploader_account_id, idempotency_key, status,
                     original_filename, declared_content_type, declared_size_bytes, sha256,
                     storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                     upload_session_expires_at, confirmed_content_type, confirmed_size_bytes,
                     storage_version_id, storage_encryption, storage_uploaded_at, upload_confirmed_at,
                     quarantine_storage_bucket, quarantine_storage_key, quarantine_storage_version_id,
                     source_cleanup_pending, created_at, updated_at)
                VALUES (?, ?, 1, ?, ?, 'OCR_PENDING', 'document.pdf', 'application/pdf', 1024, ?,
                        'private-bucket', ?, ?, ?, ?, 'application/pdf', 1024,
                        'source-version', 'AES256', ?, ?, 'private-bucket', ?, 'source-version', FALSE, ?, ?)
                """.trimIndent(),
                ids.versionId,
                ids.documentId,
                accountId,
                UUID.randomUUID(),
                SHA256,
                "quarantine/company-documents/2026/08/${ids.documentId}/${ids.versionId}",
                NOW,
                NOW.plusMinutes(10),
                NOW.plusMinutes(30),
                NOW,
                NOW,
                "quarantine/company-documents/2026/08/${ids.documentId}/${ids.versionId}",
                NOW,
                NOW,
            )
            jdbcTemplate.update(
                """
                INSERT INTO company_document_ocr_jobs
                    (id, version_id, sha256, processing_generation, status, attempt_count, next_attempt_at,
                     created_at, updated_at)
                VALUES (?, ?, ?, 1, 'PENDING', 0, ?, ?, ?)
                """.trimIndent(),
                ids.jobId,
                ids.versionId,
                SHA256,
                NOW,
                NOW,
                NOW,
            )
        }
        return ids
    }

    private fun makePendingVersionCandidate(companyBusinessNumber: String): UUID {
        val currentVersionId = UUID.randomUUID()
        val currentOcrJobId = UUID.randomUUID()
        TransactionTemplate(DataSourceTransactionManager(jdbcTemplate.dataSource!!)).executeWithoutResult {
            jdbcTemplate.update(
                "UPDATE company_document_versions SET version_number=2, replaces_version_id=? WHERE id=?",
                currentVersionId,
                ids.versionId,
            )
            jdbcTemplate.update(
                """
                INSERT INTO company_document_versions
                    (id, document_id, version_number, uploader_account_id, uploader_display_name_snapshot,
                     idempotency_key, status, original_filename, declared_content_type, declared_size_bytes, sha256,
                     storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                     upload_session_expires_at, confirmed_content_type, confirmed_size_bytes,
                     storage_version_id, storage_encryption, storage_uploaded_at, upload_confirmed_at,
                     quarantine_storage_bucket, quarantine_storage_key, quarantine_storage_version_id,
                     source_cleanup_pending, activated_at, created_at, updated_at)
                SELECT ?, document_id, 1, uploader_account_id, uploader_display_name_snapshot,
                       ?, 'VERIFIED', original_filename, declared_content_type, declared_size_bytes, sha256,
                       storage_bucket, ?, upload_url_issued_at, upload_url_expires_at,
                       upload_session_expires_at, confirmed_content_type, confirmed_size_bytes,
                       'current-version', storage_encryption, storage_uploaded_at, upload_confirmed_at,
                       storage_bucket, ?, 'source-version',
                       FALSE, ?, created_at, ?
                FROM company_document_versions WHERE id=?
                """.trimIndent(),
                currentVersionId,
                UUID.randomUUID(),
                "managed/company-documents/2026/08/${ids.documentId}/$currentVersionId",
                "quarantine/company-documents/2026/08/${ids.documentId}/$currentVersionId",
                NOW,
                NOW,
                ids.versionId,
            )
            jdbcTemplate.update(
                """
                INSERT INTO company_document_ocr_jobs
                    (id, version_id, sha256, processing_generation, status, attempt_count,
                     last_attempt_started_at, engine, engine_version, model_version,
                     result_digest, processed_at, created_at, updated_at)
                VALUES (?, ?, ?, 1, 'SUCCEEDED', 1, ?, 'paddleocr', '3.7.0', 'PP-OCRv5:korean',
                        ?, ?, ?, ?)
                """.trimIndent(),
                currentOcrJobId,
                currentVersionId,
                SHA256,
                NOW.minusSeconds(1),
                RESULT_DIGEST,
                NOW,
                NOW.minusSeconds(1),
                NOW,
            )
            jdbcTemplate.update(
                """
                INSERT INTO business_registration_ocr_results
                    (id, ocr_job_id, version_id, sha256,
                     business_number_normalized, business_number_confidence,
                     company_name_raw, company_name_normalized, company_name_confidence, company_name_provenance,
                     representative_name_normalized, representative_name_confidence,
                     opening_date_normalized, opening_date_confidence,
                     business_address_raw, business_address_normalized,
                     business_address_confidence, business_address_provenance,
                     detected_content_type, page_count, engine, engine_version, model_version,
                     duration_ms, result_digest, extracted_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, '1000000009', 0.9800,
                        '주식회사 테스트', '주식회사 테스트', 0.9750,
                        'BUSINESS_REGISTRATION_CERTIFICATE_OCR',
                        '테스트', 0.9700, '20260813', 0.9600,
                        '서울특별시 중구 세종대로 110', '서울특별시 중구 세종대로 110', 0.9550,
                        'BUSINESS_REGISTRATION_CERTIFICATE_OCR',
                        'application/pdf', 1, 'paddleocr', '3.7.0', 'PP-OCRv5:korean',
                        7312, ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                currentOcrJobId,
                currentVersionId,
                SHA256,
                RESULT_DIGEST,
                NOW,
                NOW,
                NOW,
            )
            jdbcTemplate.update(
                "UPDATE company_documents SET current_version_id=?, replacement_candidate_version_id=? WHERE id=?",
                currentVersionId,
                ids.versionId,
                ids.documentId,
            )
        }
        val companyId = insertCompany(companyBusinessNumber)
        jdbcTemplate.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, ids.documentId)
        insertMembership(ids.accountId, companyId, "AGENT")
        return currentVersionId
    }

    private fun insertAccount(prefix: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "$prefix-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(businessNumber: String = "1234567891"): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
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

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        role: String,
        status: String = "ACTIVE",
    ) {
        jdbcTemplate.insertCompanyMembershipFixture(
            accountId,
            companyId,
            role,
            status,
            NOW,
            ids.accountId,
        )
    }

    private fun status(
        table: String,
        id: UUID,
    ): String = requireNotNull(jdbcTemplate.queryForObject("SELECT status FROM $table WHERE id = ?", String::class.java, id))

    private fun promotionState(): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT state FROM company_document_managed_promotions WHERE id = ?",
                String::class.java,
                PROMOTION_ID,
            ),
        )

    private fun promotionPurgePassCount(): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT purge_pass_count FROM company_document_managed_promotions WHERE id = ?",
                Int::class.java,
                PROMOTION_ID,
            ),
        )

    private fun promotionLeaseOwner(): UUID? =
        jdbcTemplate.queryForObject(
            "SELECT lease_owner FROM company_document_managed_promotions WHERE id = ?",
            UUID::class.java,
            PROMOTION_ID,
        )

    private fun documentPointer(column: String): UUID? =
        jdbcTemplate.queryForObject("SELECT $column FROM company_documents WHERE id=?", UUID::class.java, ids.documentId)

    private fun documentCompanyId(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT company_id FROM company_documents WHERE id=?",
                Long::class.java,
                ids.documentId,
            ),
        )

    private fun rowCount(
        table: String,
        versionId: UUID,
    ): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM $table WHERE version_id=?",
                Int::class.java,
                versionId,
            ),
        )

    private data class TestIds(
        val accountId: Long,
        val documentId: UUID,
        val versionId: UUID,
        val jobId: UUID,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2030-08-13T09:00:00+09:00")
        val ISSUE_DATE: LocalDate = LocalDate.of(2030, 8, 13)
        val LEASE_ONE: UUID = UUID.fromString("10000000-0000-0000-0000-000000000075")
        val LEASE_TWO: UUID = UUID.fromString("20000000-0000-0000-0000-000000000075")
        val RESULT_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000075")
        val VERIFICATION_JOB_ID: UUID = UUID.fromString("40000000-0000-0000-0000-000000000075")
        val PROMOTION_ID: UUID = UUID.fromString("50000000-0000-0000-0000-000000000075")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val RESULT_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
    }
}
