package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.companymerge.FinalizedCompanyMergeCleanupScheduler
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgePersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgeStoragePort
import kr.co.mate.mate_api.application.port.out.companymerge.ClaimCompanyMergeCleanupCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupPort
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupResult
import kr.co.mate.mate_api.application.port.out.companymerge.RetryCompanyMergeCleanupCommand
import kr.co.mate.mate_api.application.service.companydocument.ProcessCompanyDocumentPurgeService
import kr.co.mate.mate_api.application.service.companymerge.ProcessFinalizedCompanyMergeCleanupService
import kr.co.mate.mate_api.domain.companymerge.FinalizedCompanyMergeCleanupFailure
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentCleanupProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class FinalizedCompanyMergeCleanupLifecycleTest : FinalizedCompanyMergeCleanupFixture() {
    @Autowired private lateinit var cleanup: FinalizedCompanyMergeCleanupPort

    @Autowired private lateinit var documentPurge: CompanyDocumentPurgePersistencePort

    @Autowired private lateinit var context: ApplicationContext

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies,accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `문서가 없어도 예약 전에는 완료할 수 없고 완료 뒤 재실행은 아무것도 바꾸지 않는다`() {
        val f = finalized()
        val claim = requireNotNull(cleanup.claimNext(ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), now, now.plusMinutes(5))))
        val before = preserved(f.targetCompanyId)
        assertThat(
            cleanup.complete(claim, now),
        ).isEqualTo(FinalizedCompanyMergeCleanupResult.Deferred(FinalizedCompanyMergeCleanupFailure.DOCUMENTS_PENDING))
        assertThat(cleanup.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        assertThat(cleanup.complete(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Completed)
        val completed = rows("company_merge_finalized_cleanup_jobs")
        assertThat(service(now).processNext()).isFalse()
        assertThat(cleanup.complete(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.LostLease)
        assertThat(rows("company_merge_finalized_cleanup_jobs")).isEqualTo(completed)
        assertThat(preserved(f.targetCompanyId)).isEqualTo(before)
        assertThat(context.getBeansOfType(FinalizedCompanyMergeCleanupScheduler::class.java)).isEmpty()
    }

    @Test
    fun `실제 문서 worker의 저장소 실패와 복구를 기다리고 source만 파기한다`() {
        val f = finalized()
        val source = insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first)
        val target = insertDocument(f.targetCompanyId, f.reviewerAccountId)
        insertResidualRows(f)
        val before = preserved(f.targetCompanyId)
        val targetDocument = jdbc.queryForMap("SELECT * FROM company_documents WHERE id=?", target.id)
        assertThat(service(now).processNext()).isTrue()
        assertThat(job()["last_failure_code"]).isEqualTo("DOCUMENTS_PENDING")
        var fail = true
        val keys = mutableListOf<String>()
        val storage =
            CompanyDocumentPurgeStoragePort { location ->
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()
                keys += location.key
                !fail
            }

        fun purge(at: OffsetDateTime) =
            ProcessCompanyDocumentPurgeService(documentPurge, storage, CompanyDocumentCleanupProperties(), clock(at)).processNext()
        assertThat(purge(now)).isTrue()
        assertThat(
            jdbc.queryForObject("SELECT purge_state FROM company_documents WHERE id=?", String::class.java, source.id),
        ).isEqualTo("RETRY_WAIT")
        assertThat(job()["state"]).isEqualTo("RETRY_WAIT")
        fail = false
        assertThat(purge(now.plusMinutes(1))).isTrue()
        assertThat(service(now.plusMinutes(1)).processNext()).isTrue()
        assertThat(job()["state"]).isEqualTo("COMPLETED")
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_documents WHERE id=?", String::class.java, source.id),
        ).isEqualTo("PURGED")
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_document_versions WHERE document_id=?", Int::class.java, source.id),
        ).isZero()
        for (table in listOf(
            "company_membership_requests",
            "company_membership_request_applied_permissions",
            "company_membership_invitations",
            "company_membership_invitation_permissions",
            "company_membership_invitation_mail_deliveries",
            "company_membership_invitation_handoffs",
        )) {
            assertThat(rows(table)).isEmpty()
        }
        assertThat(keys).contains(source.managedKey, source.quarantineKey).doesNotContain(target.managedKey, target.quarantineKey)
        assertThat(jdbc.queryForMap("SELECT * FROM company_documents WHERE id=?", target.id)).isEqualTo(targetDocument)
        assertThat(preserved(f.targetCompanyId)).isEqualTo(before)
    }

    @Test
    fun `만료 정각 인계는 이전 소유자의 준비 완료 retry 모두 차단한다`() {
        finalized()
        val old = requireNotNull(cleanup.claimNext(ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), now, now.plusMinutes(5))))
        assertThat(cleanup.claimNext(ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), now.plusMinutes(4), now.plusMinutes(9)))).isNull()
        assertThat(cleanup.prepare(old, old.leaseUntil)).isEqualTo(FinalizedCompanyMergeCleanupResult.LostLease)
        val next =
            requireNotNull(
                cleanup.claimNext(ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), old.leaseUntil, old.leaseUntil.plusMinutes(5))),
            )
        assertThat(next.attemptCount).isEqualTo(2)
        assertThat(cleanup.prepare(old, old.leaseUntil)).isEqualTo(FinalizedCompanyMergeCleanupResult.LostLease)
        assertThat(cleanup.complete(old, old.leaseUntil)).isEqualTo(FinalizedCompanyMergeCleanupResult.LostLease)
        assertThat(
            cleanup.markRetry(
                RetryCompanyMergeCleanupCommand(old.jobId, old.leaseOwner, old.attemptCount, old.leaseUntil, old.leaseUntil.plusMinutes(1)),
                FinalizedCompanyMergeCleanupFailure.PERSISTENCE_FAILURE,
            ),
        ).isFalse()
        assertThat(cleanup.prepare(next, old.leaseUntil)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        assertThat(cleanup.complete(next, old.leaseUntil)).isEqualTo(FinalizedCompanyMergeCleanupResult.Completed)
    }

    @Test
    fun `나노초 입력은 DB와 같은 lease를 반환하고 너무 짧은 lease와 retry는 거부한다`() {
        finalized()
        assertThatThrownBy {
            cleanup.claimNext(ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), now, now.plusNanos(999)))
        }.isInstanceOf(IllegalArgumentException::class.java)
        val at = now.plusNanos(789)
        val claim =
            requireNotNull(cleanup.claimNext(ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), at, at.plusMinutes(5).plusNanos(555))))
        assertThat(claim.leaseUntil.nano).isZero()
        assertThat(cleanup.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        assertThatThrownBy {
            cleanup.markRetry(
                RetryCompanyMergeCleanupCommand(claim.jobId, claim.leaseOwner, claim.attemptCount, at, at.plusNanos(999)),
                FinalizedCompanyMergeCleanupFailure.DOCUMENTS_PENDING,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(
            cleanup.markRetry(
                RetryCompanyMergeCleanupCommand(claim.jobId, claim.leaseOwner, claim.attemptCount, at, at.plusNanos(1999)),
                FinalizedCompanyMergeCleanupFailure.DOCUMENTS_PENDING,
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT next_attempt_at - updated_at = interval '1 microsecond' FROM company_merge_finalized_cleanup_jobs",
                Boolean::class.java,
            ),
        ).isTrue()
    }

    @Test
    fun `보호 작업은 한 시간 보류하고 다음 정상 작업을 완료한다`() {
        val protected = finalized()
        jdbc.update(
            "UPDATE business_identities SET unverified_company_id=? WHERE verified_company_id=?",
            protected.sourceCompanyId,
            protected.targetCompanyId,
        )
        val normal = finalized()
        assertThat(service(now).processNext()).isTrue()
        assertThat(
            jdbc.queryForMap(
                "SELECT state,last_failure_code,next_attempt_at-updated_at=interval '1 hour' AS delayed FROM company_merge_finalized_cleanup_jobs WHERE case_id=?",
                protected.caseId,
            ),
        ).containsEntry("state", "RETRY_WAIT").containsEntry("last_failure_code", "PROTECTED_IDENTITY").containsEntry("delayed", true)
        assertThat(service(now).processNext()).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT state FROM company_merge_finalized_cleanup_jobs WHERE case_id=?",
                String::class.java,
                normal.caseId,
            ),
        ).isEqualTo("COMPLETED")
    }

    @Test
    fun `DB 자료 삭제 실패는 job 완료와 함께 rollback되고 retry 뒤 복구된다`() {
        val f = finalized()
        val industryId = jdbc.queryForObject("SELECT id FROM industries ORDER BY id LIMIT 1", Long::class.java)!!
        jdbc.update(
            "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,version,created_at,updated_at) VALUES (?,?,false,'USER_CONFIRMED',1,?,?)",
            f.sourceCompanyId,
            industryId,
            now,
            now,
        )
        val claim = requireNotNull(cleanup.claimNext(ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), now, now.plusMinutes(5))))
        assertThat(cleanup.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        val before = rows("company_industries") to rows("company_merge_finalized_cleanup_jobs")
        jdbc.execute(
            "CREATE FUNCTION mat227_fail_purge() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'forced source purge failure'; END $$",
        )
        jdbc.execute(
            "CREATE TRIGGER mat227_fail_purge BEFORE DELETE ON company_industries FOR EACH ROW EXECUTE FUNCTION mat227_fail_purge()",
        )
        try {
            assertThatThrownBy { cleanup.complete(claim, now) }.rootCause().hasMessageContaining("forced source purge failure")
            assertThat(rows("company_industries") to rows("company_merge_finalized_cleanup_jobs")).isEqualTo(before)
            assertThat(
                cleanup.markRetry(
                    RetryCompanyMergeCleanupCommand(claim.jobId, claim.leaseOwner, claim.attemptCount, now, now.plusMinutes(1)),
                    FinalizedCompanyMergeCleanupFailure.PERSISTENCE_FAILURE,
                ),
            ).isTrue()
        } finally {
            jdbc.execute("DROP TRIGGER mat227_fail_purge ON company_industries")
            jdbc.execute("DROP FUNCTION mat227_fail_purge()")
        }
        assertThat(service(now.plusMinutes(1)).processNext()).isTrue()
        assertThat(rows("company_industries")).isEmpty()
        assertThat(job()["state"]).isEqualTo("COMPLETED")
    }

    @ParameterizedTest
    @ValueSource(strings = ["TRANSFER", "SKIP"])
    fun `실제 finalize 수동 설정 결과는 source 정리 뒤에도 동일하다`(decision: String) {
        val f = insertCase(listOf("APPROVED_VIEWER"), decision)
        val industry = jdbc.queryForObject("SELECT id FROM industries ORDER BY id LIMIT 1", Long::class.java)!!
        jdbc.update("UPDATE companies SET preferred_bid_notice_amount_range='BELOW_100_MILLION' WHERE id=?", f.sourceCompanyId)
        jdbc.update(
            "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,confirmed_by_account_id,confirmed_at,version,created_at,updated_at) VALUES (?,?,false,'USER_CONFIRMED',?,?,1,?,?)",
            f.sourceCompanyId,
            industry,
            f.reviewerAccountId,
            now,
            now,
            now,
        )
        jdbc.update(
            "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,value_source,version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at) VALUES (?,?,?,?,?,1000000,'ADMIN_MANUAL',1,true,?,?,?,?)",
            UUID.randomUUID(),
            f.sourceCompanyId,
            industry,
            "manual",
            "manual",
            f.reviewerAccountId,
            now,
            now,
            now,
        )
        jdbc.update(
            "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source,version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at) VALUES (?,?,'WOMEN_OWNED','YES','ADMIN_MANUAL',1,true,?,?,?,?)",
            UUID.randomUUID(),
            f.sourceCompanyId,
            f.reviewerAccountId,
            now,
            now,
            now,
        )
        assertThat(
            finalizeCommands.finalize(FinalizeCompanyMergePersistenceCommand(f.reviewerAccountId, f.targetCompanyId, f.caseId, 1, now)),
        ).isInstanceOf(CompanyMergePersistenceOutcome.Success::class.java)
        val tables = listOf("company_industries", "company_construction_capability_entries", "company_public_certification_values")
        val before =
            tables.associateWith {
                jdbc.queryForList("SELECT * FROM $it t WHERE company_id=? ORDER BY to_jsonb(t)::text", f.targetCompanyId)
            }
        assertThat(before.values.map { it.size }).containsOnly(if (decision == "TRANSFER") 1 else 0)
        val preserved = preserved(f.targetCompanyId)
        assertThat(service(now).processNext()).isTrue()
        tables.forEach { table ->
            assertThat(
                jdbc.queryForList("SELECT * FROM $table t WHERE company_id=? ORDER BY to_jsonb(t)::text", f.targetCompanyId),
            ).isEqualTo(before[table])
            assertThat(jdbc.queryForObject("SELECT count(*) FROM $table WHERE company_id=?", Int::class.java, f.sourceCompanyId)).isZero()
        }
        assertThat(preserved(f.targetCompanyId)).isEqualTo(preserved)
        assertThat(job()["state"]).isEqualTo("COMPLETED")
    }

    private fun insertResidualRows(f: Fixture) {
        val sourceCompanyId = f.sourceCompanyId
        val sourceAccountId = f.sourceAccounts.first().first
        val sourcePositionId = f.sourcePositionId
        val reviewerAccountId = f.reviewerAccountId
        val sourceMembershipId =
            jdbc.queryForObject(
                "SELECT id FROM company_memberships WHERE company_id=? AND account_id=?",
                Long::class.java,
                sourceCompanyId,
                sourceAccountId,
            )!!
        jdbc.update(
            "INSERT INTO company_merge_contacts(case_id,source_company_id,actor_account_id,actor_membership_id,type,idempotency_key,request_hash,message,created_at) VALUES (?,?,?,?,'INQUIRY',?,?,?,?)",
            f.caseId,
            sourceCompanyId,
            sourceAccountId,
            sourceMembershipId,
            UUID.randomUUID(),
            "a".repeat(64),
            "보존할 문의",
            now.minusMinutes(1),
        )
        val requestId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_membership_requests(
                        account_id,company_id,requested_representative,requested_position_id,status,version,
                        decided_by_account_id,decision_at,applied_representative,applied_position_id,applied_membership_id,
                        created_at,updated_at,completed_at
                    ) VALUES (?,?,FALSE,?,'APPROVED',1,?,?,FALSE,?,?, ?,?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    sourceAccountId,
                    sourceCompanyId,
                    sourcePositionId,
                    reviewerAccountId,
                    now.minusDays(2),
                    sourcePositionId,
                    sourceMembershipId,
                    now.minusDays(3),
                    now.minusDays(2),
                    now.minusDays(2),
                ),
            )
        jdbc.update(
            "INSERT INTO company_membership_request_applied_permissions(request_id,permission_code,created_at) VALUES (?,'COMPANY_INFORMATION_VIEW',?)",
            requestId,
            now.minusDays(2),
        )
        val invitationId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_membership_invitations(
                        company_id,invited_email,invitee_display_name,invited_by_account_id,representative,
                        proposed_position_name,status,version,delivery_version,expires_at,canceled_at,created_at,updated_at,completed_at
                    ) VALUES (?,'cleanup-invitee@example.com','초대 대상',?,FALSE,'사원','CANCELED',2,1,?,?,?,?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    sourceCompanyId,
                    sourceAccountId,
                    now.plusDays(1),
                    now.minusMinutes(1),
                    now.minusDays(1),
                    now.minusMinutes(1),
                    now.minusMinutes(1),
                ),
            )
        jdbc.update(
            "INSERT INTO company_membership_invitation_permissions(invitation_id,permission_code,created_at) VALUES (?,'COMPANY_INFORMATION_VIEW',?)",
            invitationId,
            now.minusDays(1),
        )
        jdbc.update(
            "INSERT INTO company_membership_invitation_mail_deliveries(invitation_id,delivery_version,status,requested_at) VALUES (?,1,'PENDING',?)",
            invitationId,
            now.minusDays(1),
        )
        jdbc.update(
            "INSERT INTO company_membership_invitation_handoffs(handoff_digest,invitation_id,invitation_delivery_version,expires_at,created_at) VALUES (?,?,1,?,?)",
            "e".repeat(64),
            invitationId,
            now.plusHours(1),
            now.minusDays(1),
        )
    }

    @Test
    fun independentCompletion_jobWriteFailsAfterPurge_rollsBackOwnedRowsAndRecovers() {
        val f = finalized()
        insertIndependentIndustry(f.sourceCompanyId)
        val claim = processingClaim(f)
        assertThat(cleanup.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        val before = rows("company_industries") to rows("company_merge_finalized_cleanup_jobs")
        val history = preserved(f.targetCompanyId)
        jdbc.execute(
            """
            CREATE FUNCTION mat227_reject_completion() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
                IF NEW.state='COMPLETED' THEN
                    IF EXISTS (SELECT 1 FROM company_industries WHERE company_id=NEW.source_company_id) THEN
                        RAISE EXCEPTION 'owned rows were not purged';
                    END IF;
                    RAISE EXCEPTION 'forced completion failure after purge';
                END IF;
                RETURN NEW;
            END $$
            """.trimIndent(),
        )
        jdbc.execute(
            "CREATE TRIGGER mat227_reject_completion BEFORE UPDATE ON company_merge_finalized_cleanup_jobs " +
                "FOR EACH ROW EXECUTE FUNCTION mat227_reject_completion()",
        )
        try {
            assertThatThrownBy { cleanup.complete(claim, now) }
                .rootCause()
                .hasMessageContaining("forced completion failure after purge")
            assertThat(rows("company_industries") to rows("company_merge_finalized_cleanup_jobs")).isEqualTo(before)
            assertThat(preserved(f.targetCompanyId)).isEqualTo(history)
            assertThat(
                cleanup.markRetry(
                    RetryCompanyMergeCleanupCommand(claim.jobId, claim.leaseOwner, claim.attemptCount, now, now.plusMinutes(1)),
                    FinalizedCompanyMergeCleanupFailure.PERSISTENCE_FAILURE,
                ),
            ).isTrue()
        } finally {
            jdbc.execute("DROP TRIGGER mat227_reject_completion ON company_merge_finalized_cleanup_jobs")
            jdbc.execute("DROP FUNCTION mat227_reject_completion()")
        }
        assertThat(service(now.plusMinutes(1)).processNext()).isTrue()
        assertThat(rows("company_industries")).isEmpty()
        assertThat(job()["state"]).isEqualTo("COMPLETED")
        assertThat(job()["attempt_count"]).isEqualTo(2)
        assertThat(preserved(f.targetCompanyId)).isEqualTo(history)
    }

    @Test
    fun independentCompletion_oneOfTwoDocumentsPurged_waitsForLastDocument() {
        val f = finalized()
        insertIndependentIndustry(f.sourceCompanyId)
        val first = insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first)
        // 회사/문서종류별 ACTIVE 한 건 제약을 지키며 과거 삭제 문서와 현재 문서가 공존하는 상태를 만든다.
        jdbc.update(
            "UPDATE company_documents SET status='DELETED',deleted_at=?,purge_after=?,purge_state='PENDING'," +
                "purge_attempt_count=0,purge_next_attempt_at=?,updated_at=? WHERE id=?",
            now.minusDays(30),
            now,
            now,
            now.minusDays(30),
            first.id,
        )
        val sourceDocuments = listOf(first, insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first))
        val claim = processingClaim(f)
        assertThat(cleanup.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        val before = rows("company_industries") to rows("company_merge_finalized_cleanup_jobs")
        val history = preserved(f.targetCompanyId)
        val deletedKeys = mutableListOf<String>()
        val worker =
            ProcessCompanyDocumentPurgeService(
                documentPurge,
                CompanyDocumentPurgeStoragePort { location ->
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()
                    deletedKeys += location.key
                    true
                },
                CompanyDocumentCleanupProperties(),
                clock(now),
            )
        assertThat(worker.processNext()).isTrue()
        assertThat(rows("company_documents").map { it["status"] }).containsExactlyInAnyOrder("PURGED", "DELETED")
        assertThat(
            cleanup.complete(claim, now),
        ).isEqualTo(FinalizedCompanyMergeCleanupResult.Deferred(FinalizedCompanyMergeCleanupFailure.DOCUMENTS_PENDING))
        assertThat(rows("company_industries") to rows("company_merge_finalized_cleanup_jobs")).isEqualTo(before)
        assertThat(worker.processNext()).isTrue()
        assertThat(rows("company_documents").map { it["status"] }).containsOnly("PURGED")
        assertThat(cleanup.complete(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Completed)
        assertThat(rows("company_industries")).isEmpty()
        assertThat(rows("company_document_versions")).isEmpty()
        assertThat(deletedKeys).containsExactlyInAnyOrderElementsOf(sourceDocuments.flatMap { listOf(it.managedKey, it.quarantineKey) })
        assertThat(job()["state"]).isEqualTo("COMPLETED")
        assertThat(preserved(f.targetCompanyId)).isEqualTo(history)
    }

    @Test
    fun independentCompletion_identityAttachedAfterPreparation_defersWithoutDeletingOwnedRows() {
        val f = finalized()
        insertIndependentIndustry(f.sourceCompanyId)
        val claim = processingClaim(f)
        assertThat(cleanup.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        jdbc.update(
            "UPDATE business_identities SET unverified_company_id=? WHERE verified_company_id=?",
            f.sourceCompanyId,
            f.targetCompanyId,
        )
        val before = rows("company_industries") to rows("company_merge_finalized_cleanup_jobs")
        val identity = rows("business_identities")
        val history = preserved(f.targetCompanyId)
        assertThat(
            cleanup.complete(claim, now),
        ).isEqualTo(FinalizedCompanyMergeCleanupResult.Deferred(FinalizedCompanyMergeCleanupFailure.PROTECTED_IDENTITY))
        assertThat(rows("company_industries") to rows("company_merge_finalized_cleanup_jobs")).isEqualTo(before)
        assertThat(rows("business_identities")).isEqualTo(identity)
        assertThat(preserved(f.targetCompanyId)).isEqualTo(history)
    }

    @Test
    fun independentOwnedTime_childUpdatedAtLeaseEnd_rejectsBeforeAnyWrite() {
        val f = finalized()
        insertIndependentIndustry(f.sourceCompanyId)
        val claim = processingClaim(f)
        jdbc.update("UPDATE company_industries SET updated_at=? WHERE company_id=?", claim.leaseUntil, f.sourceCompanyId)
        val before =
            listOf("companies", "company_industries", "company_merge_finalized_cleanup_jobs", "company_documents")
                .associateWith(::rows)
        assertThat(cleanup.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.LostLease)
        assertThat(cleanup.complete(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.LostLease)
        assertThat(before.keys.associateWith(::rows)).isEqualTo(before)
    }

    @Test
    fun independentOwnedTime_childUpdatedAfterPreparation_completesAtNewTimeWithinLease() {
        val f = finalized()
        insertIndependentIndustry(f.sourceCompanyId)
        val claim = processingClaim(f)
        assertThat(cleanup.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        val childUpdatedAt = now.plusMinutes(1)
        jdbc.update("UPDATE company_industries SET updated_at=? WHERE company_id=?", childUpdatedAt, f.sourceCompanyId)
        val history = preserved(f.targetCompanyId)
        assertThat(cleanup.complete(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Completed)
        assertThat(
            jdbc.queryForObject(
                "SELECT state='COMPLETED' AND completed_at>=? AND completed_at<? " +
                    "AND updated_at=completed_at AND documents_scheduled_at=? " +
                    "FROM company_merge_finalized_cleanup_jobs WHERE id=?",
                Boolean::class.java,
                childUpdatedAt,
                claim.leaseUntil,
                now,
                claim.jobId,
            ),
        ).isTrue()
        assertThat(rows("company_industries")).isEmpty()
        assertThat(preserved(f.targetCompanyId)).isEqualTo(history)
    }

    private fun insertIndependentIndustry(companyId: Long) {
        val industryId = jdbc.queryForObject("SELECT id FROM industries ORDER BY id LIMIT 1", Long::class.java)!!
        jdbc.update(
            "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,version,created_at,updated_at) " +
                "VALUES (?,?,false,'USER_CONFIRMED',1,?,?)",
            companyId,
            industryId,
            now,
            now,
        )
    }

    private fun service(at: OffsetDateTime) = ProcessFinalizedCompanyMergeCleanupService(cleanup, clock(at))

    private fun clock(at: OffsetDateTime) = Clock.fixed(at.toInstant(), ZoneOffset.UTC)

    private fun job() = rows("company_merge_finalized_cleanup_jobs").single()

    private fun preserved(targetId: Long) =
        listOf(
            "accounts",
            "company_memberships",
            "company_membership_permissions",
            "company_positions",
            "company_merge_cases",
            "company_merge_member_decisions",
            "company_merge_contacts",
        ).associateWith(::rows) +
            mapOf("target" to jdbc.queryForList("SELECT * FROM companies WHERE id=?", targetId))
}
