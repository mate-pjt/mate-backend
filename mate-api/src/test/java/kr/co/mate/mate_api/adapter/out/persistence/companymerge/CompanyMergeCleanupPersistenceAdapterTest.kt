package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.ClaimCompanyMergeCleanupCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupCompletion
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.RetryCompanyMergeCleanupCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.reset
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeCleanupPersistenceAdapterTest {
    @Autowired private lateinit var persistence: CompanyMergeCleanupPersistencePort

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @MockitoSpyBean
    private lateinit var purger: CompanyMergeOwnedDataPurger

    @BeforeEach
    fun setUp() {
        reset(purger)
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @ParameterizedTest
    @ValueSource(longs = [-1000, 0])
    fun independentCleanup_purgedDocumentLater_rechecksExclusiveLeaseBeforeAnyDelete(nanos: Long) {
        val f = insertFixture(documentStatus = "PURGED")
        val claim = claim(NOW)
        val purgedAt = claim.leaseUntil.plusNanos(nanos)
        jdbc.update("UPDATE company_documents SET purged_at=?,updated_at=? WHERE company_id=?", purgedAt, purgedAt, f.sourceCompanyId)
        val before = independentCleanupSnapshot()
        val result = persistence.complete(claim, NOW.minusMinutes(1))
        if (nanos == 0L) {
            assertThat(result).isEqualTo(CompanyMergeCleanupCompletion.LOST_LEASE)
            assertThat(independentCleanupSnapshot()).isEqualTo(before)
        } else {
            assertThat(result).isEqualTo(CompanyMergeCleanupCompletion.COMPLETED)
            assertThat(timestamp("SELECT cleanup_completed_at FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(purgedAt)
            assertThat(timestamp("SELECT completed_at FROM company_merge_cleanup_jobs WHERE id=?", claim.jobId)).isEqualTo(purgedAt)
            assertThat(timestamp("SELECT updated_at FROM company_merge_cleanup_jobs WHERE id=?", claim.jobId)).isEqualTo(purgedAt)
            assertThat(
                jdbc.queryForObject("SELECT count(*) FROM company_industries WHERE company_id=?", Int::class.java, f.sourceCompanyId),
            ).isZero()
        }
    }

    @Test
    fun independentCleanup_retryAfterClockRollback_keepsDelayFromEffectiveFailureAndRejectsStaleLease() {
        val f = insertFixture(documentStatus = "PROCESSING")
        val claim = claim(NOW)
        val request =
            RetryCompanyMergeCleanupCommand(claim.jobId, claim.leaseOwner, claim.attemptCount, NOW.minusMinutes(2), NOW.plusMinutes(3))
        val before = independentCleanupSnapshot()
        assertThat(persistence.markRetry(request.copy(leaseOwner = UUID.randomUUID()))).isFalse()
        assertThat(independentCleanupSnapshot()).isEqualTo(before)
        assertThat(persistence.markRetry(request)).isTrue()
        assertThat(timestamp("SELECT updated_at FROM company_merge_cleanup_jobs WHERE id=?", claim.jobId)).isEqualTo(NOW)
        assertThat(
            timestamp("SELECT next_attempt_at FROM company_merge_cleanup_jobs WHERE id=?", claim.jobId),
        ).isEqualTo(NOW.plusMinutes(5))
        assertThat(persistence.claimNext(claimCommand(NOW.plusMinutes(5).minusNanos(1000)))).isNull()
        val next = claim(NOW.plusMinutes(5))
        assertThat(next.attemptCount).isEqualTo(2)
        assertThat(next.leaseUntil).isEqualTo(NOW.plusMinutes(10))
        val current = independentCleanupSnapshot()
        assertThat(
            persistence.markRetry(
                RetryCompanyMergeCleanupCommand(
                    next.jobId,
                    next.leaseOwner,
                    next.attemptCount,
                    next.leaseUntil,
                    next.leaseUntil.plusMinutes(5),
                ),
            ),
        ).isFalse()
        assertThat(independentCleanupSnapshot()).isEqualTo(current)
        assertThat(jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, f.caseId))
            .isEqualTo("CLEANUP_PENDING")
    }

    private fun independentCleanupSnapshot(): Map<String, List<Map<String, Any?>>> =
        listOf(
            "company_merge_cases",
            "company_merge_cleanup_jobs",
            "company_documents",
            "company_industries",
            "companies",
            "company_memberships",
            "company_membership_permissions",
            "company_membership_requests",
            "company_membership_invitations",
            "company_membership_invitation_permissions",
            "company_membership_invitation_handoffs",
            "company_membership_invitation_mail_deliveries",
            "company_merge_contacts",
            "account_notifications",
        ).associateWith { table -> jdbc.queryForList("SELECT * FROM $table ORDER BY 1,2") }

    @Test
    fun `마이크로초 미만의 lease 직전 완료는 반올림으로 소유권을 잃지 않는다`() {
        val fixture = insertFixture(documentStatus = "PURGED")
        val claim = claim(NOW)
        val justBefore = claim.leaseUntil.minusNanos(1)
        assertThat(persistence.complete(claim, justBefore)).isEqualTo(CompanyMergeCleanupCompletion.COMPLETED)
        assertThat(timestamp("SELECT cleanup_completed_at FROM company_merge_cases WHERE id=?", fixture.caseId))
            .isEqualTo(claim.leaseUntil.minusNanos(1000))
    }

    @Test
    fun `재시도 시각 직전 claim은 다음 마이크로초로 반올림하지 않는다`() {
        insertFixture(documentStatus = "PURGED")
        val first = claim(NOW)
        val dueAt = NOW.plusMinutes(1)
        assertThat(persistence.markRetry(RetryCompanyMergeCleanupCommand(first.jobId, first.leaseOwner, first.attemptCount, NOW, dueAt)))
            .isTrue()
        assertThat(persistence.claimNext(claimCommand(dueAt.minusNanos(1)))).isNull()
        assertThat(persistence.claimNext(claimCommand(dueAt))?.attemptCount).isEqualTo(2)
    }

    @Test
    fun `문서가 모두 지워지면 승인 allowlist만 삭제하고 최소 이력과 Account를 보존한다`() {
        val fixture = insertFixture(documentStatus = "PURGED")

        val claim = claim(NOW)
        assertThat(persistence.complete(claim, NOW)).isEqualTo(CompanyMergeCleanupCompletion.COMPLETED)
        assertThat(persistence.claimNext(claimCommand(NOW))).isNull()

        listOf(
            "company_industries",
            "company_membership_request_applied_permissions",
            "company_membership_requests",
            "company_membership_invitation_handoffs",
            "company_membership_invitation_mail_deliveries",
            "company_membership_invitation_permissions",
            "company_membership_invitations",
        ).forEach { table ->
            assertThat(jdbc.queryForObject("SELECT count(*) FROM $table", Int::class.java)).isZero()
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts", Int::class.java)).isEqualTo(2)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM companies WHERE id=?", Int::class.java, fixture.sourceCompanyId)).isEqualTo(1)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE company_id=?", Int::class.java, fixture.sourceCompanyId),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_membership_permissions WHERE membership_id=?",
                Int::class.java,
                fixture.sourceMembershipId,
            ),
        ).isGreaterThan(0)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_positions WHERE company_id=?", Int::class.java, fixture.sourceCompanyId),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_merge_member_decisions WHERE case_id=?", Int::class.java, fixture.caseId),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_merge_contacts WHERE case_id=?", Int::class.java, fixture.caseId),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE resource_id=?", Int::class.java, fixture.caseId),
        ).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, fixture.caseId))
            .isEqualTo("CLEANUP_COMPLETED")
        assertThat(jdbc.queryForObject("SELECT state FROM company_merge_cleanup_jobs WHERE case_id=?", String::class.java, fixture.caseId))
            .isEqualTo("COMPLETED")
    }

    @Test
    fun `문서가 남으면 attempt를 한 번만 올려 기다리고 만료 lease는 다음 attempt로 회수한다`() {
        val fixture = insertFixture(documentStatus = "PROCESSING")

        val first = claim(NOW)
        assertThat(persistence.complete(first, NOW)).isEqualTo(CompanyMergeCleanupCompletion.DOCUMENTS_PENDING)
        assertThat(
            persistence.markRetry(
                RetryCompanyMergeCleanupCommand(first.jobId, first.leaseOwner, first.attemptCount, NOW, NOW.plusMinutes(1)),
            ),
        ).isTrue()
        val waiting = jdbc.queryForMap("SELECT * FROM company_merge_cleanup_jobs WHERE case_id=?", fixture.caseId)
        assertThat(waiting["state"]).isEqualTo("RETRY_WAIT")
        assertThat(waiting["attempt_count"]).isEqualTo(1)
        assertThat(timestamp("SELECT next_attempt_at FROM company_merge_cleanup_jobs WHERE case_id=?", fixture.caseId))
            .isEqualTo(NOW.plusMinutes(1))

        val secondOwner = UUID.fromString("00000000-0000-0000-0000-000000000302")
        val second =
            requireNotNull(
                persistence.claimNext(
                    claimCommand(NOW.plusMinutes(1), secondOwner),
                ),
            )
        assertThat(second.attemptCount).isEqualTo(2)
        assertThat(
            persistence.markRetry(
                RetryCompanyMergeCleanupCommand(
                    second.jobId,
                    second.leaseOwner,
                    second.attemptCount,
                    NOW.plusMinutes(2),
                    NOW.plusMinutes(7),
                ),
            ),
        ).isTrue()
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM company_merge_cleanup_jobs WHERE id=?", Int::class.java, second.jobId))
            .isEqualTo(2)

        val staleOwner = UUID.fromString("00000000-0000-0000-0000-000000000303")
        jdbc.update(
            """
            UPDATE company_merge_cleanup_jobs
            SET state='PROCESSING',next_attempt_at=NULL,lease_owner=?,lease_until=?,last_started_at=?,updated_at=?
            WHERE id=?
            """.trimIndent(),
            staleOwner,
            NOW.plusMinutes(8),
            NOW.plusMinutes(3),
            NOW.plusMinutes(3),
            second.jobId,
        )
        val reclaimed =
            requireNotNull(
                persistence.claimNext(
                    ClaimCompanyMergeCleanupCommand(UUID.randomUUID(), NOW.plusMinutes(8), NOW.plusMinutes(13)),
                ),
            )
        assertThat(reclaimed.attemptCount).isEqualTo(3)
    }

    @Test
    fun `allowlist 삭제 중 실패하면 전체 삭제를 되돌리고 job만 재시도한다`() {
        val fixture = insertFixture(documentStatus = "PURGED")
        doAnswer { invocation ->
            invocation.callRealMethod()
            throw IllegalStateException("test failure")
        }.`when`(purger).purge(fixture.sourceCompanyId)

        val claim = claim(NOW)
        assertThatThrownBy { persistence.complete(claim, NOW) }
            .isInstanceOf(IllegalStateException::class.java)

        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM company_industries WHERE company_id=?", Int::class.java, fixture.sourceCompanyId),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_membership_invitations WHERE company_id=?",
                Int::class.java,
                fixture.sourceCompanyId,
            ),
        ).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, fixture.caseId))
            .isEqualTo("CLEANUP_PENDING")
        var job = jdbc.queryForMap("SELECT state,attempt_count FROM company_merge_cleanup_jobs WHERE case_id=?", fixture.caseId)
        assertThat(job["state"]).isEqualTo("PROCESSING")
        assertThat(job["attempt_count"]).isEqualTo(1)
        assertThat(
            persistence.markRetry(
                RetryCompanyMergeCleanupCommand(claim.jobId, claim.leaseOwner, claim.attemptCount, NOW, NOW.plusMinutes(1)),
            ),
        ).isTrue()
        job = jdbc.queryForMap("SELECT state,attempt_count FROM company_merge_cleanup_jobs WHERE case_id=?", fixture.caseId)
        assertThat(job["state"]).isEqualTo("RETRY_WAIT")
        assertThat(job["attempt_count"]).isEqualTo(1)
    }

    private fun insertFixture(documentStatus: String): Fixture {
        val targetCompanyId = insertCompany("LEGACY", "인증 회사", null)
        val sourceCompanyId = insertCompany("UNVERIFIED", "삭제된 원본 회사", NOW.minusMinutes(1))
        val targetPositionId = insertPosition(targetCompanyId, "REPRESENTATIVE", "대표자")
        val sourcePositionId = insertPosition(sourceCompanyId, "CUSTOM", "사원")
        val reviewerAccountId = insertAccount("cleanup-reviewer@example.com", "검토자")
        val sourceAccountId = insertAccount("cleanup-source@example.com", "원본 구성원")
        val reviewer = insertMembership(reviewerAccountId, targetCompanyId, targetPositionId, CompanyPermissionPreset.ADMIN)
        val source = insertMembership(sourceAccountId, sourceCompanyId, sourcePositionId, CompanyPermissionPreset.VIEWER)
        jdbc.update(
            "UPDATE company_memberships SET status='REMOVED',ended_at=?,ended_by_account_id=?,updated_at=? WHERE id=?",
            NOW.minusMinutes(1),
            reviewerAccountId,
            NOW.minusMinutes(1),
            source.id,
        )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) VALUES (?,'VERIFIED',?,?,?)",
            BUSINESS_NUMBER,
            targetCompanyId,
            NOW.minusDays(10),
            NOW.minusDays(1),
        )
        val caseId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_merge_cases(
                        business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                        initiator_membership_id,revision,decision_due_at,manual_settings_decision,cleanup_started_at,created_at,updated_at
                    ) VALUES (?,'CROSS_COMPANY','CLEANUP_PENDING',?,?,?,?,2,?,'SKIP',?,?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    BUSINESS_NUMBER,
                    targetCompanyId,
                    sourceCompanyId,
                    reviewerAccountId,
                    reviewer.id,
                    NOW.minusDays(1),
                    NOW.minusMinutes(1),
                    NOW.minusDays(8),
                    NOW.minusMinutes(1),
                ),
            )
        jdbc.update(
            """
            INSERT INTO company_merge_member_decisions(
                case_id,verified_company_id,source_company_id,source_membership_id,source_account_id,
                source_position_id,source_position_type,source_position_name,decision,target_representative,
                target_position_name,permission_preset,decided_by_account_id,decided_at,created_at,updated_at
            ) VALUES (?,?,?,?,?,?,'CUSTOM','사원','REJECTED',NULL,NULL,NULL,?,?,?,?)
            """.trimIndent(),
            caseId,
            targetCompanyId,
            sourceCompanyId,
            source.id,
            sourceAccountId,
            sourcePositionId,
            reviewerAccountId,
            NOW.minusDays(1),
            NOW.minusDays(7),
            NOW.minusMinutes(1),
        )
        jdbc.update(
            """
            INSERT INTO company_merge_contacts(
                case_id,source_company_id,actor_account_id,actor_membership_id,type,idempotency_key,request_hash,message,created_at
            ) VALUES (?,?,?,?, 'INQUIRY',?,?,'보존 문의',?)
            """.trimIndent(),
            caseId,
            sourceCompanyId,
            sourceAccountId,
            source.id,
            UUID.randomUUID(),
            "d".repeat(64),
            NOW.minusDays(1),
        )
        jdbc.update(
            "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) VALUES (?,'COMPANY_MERGE_CLEANUP_STARTED',?,'COMPANY_MERGE_CLEANUP_STARTED:' || ?,?)",
            sourceAccountId,
            caseId,
            caseId,
            NOW.minusMinutes(1),
        )
        jdbc.update(
            """
            INSERT INTO company_merge_cleanup_jobs(
                case_id,source_company_id,state,attempt_count,next_attempt_at,created_at,updated_at
            ) VALUES (?,?,'PENDING',0,?,?,?)
            """.trimIndent(),
            caseId,
            sourceCompanyId,
            NOW,
            NOW,
            NOW,
        )
        insertOwnedRows(sourceCompanyId, sourceAccountId, source.id, sourcePositionId, reviewerAccountId)
        insertDocument(sourceCompanyId, sourceAccountId, caseId, documentStatus)
        return Fixture(caseId, sourceCompanyId, sourceAccountId, source.id)
    }

    private fun insertOwnedRows(
        sourceCompanyId: Long,
        sourceAccountId: Long,
        sourceMembershipId: Long,
        sourcePositionId: Long,
        reviewerAccountId: Long,
    ) {
        val industryId =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM industries WHERE is_active=TRUE AND deleted_at IS NULL ORDER BY id LIMIT 1",
                    Long::class.java,
                ),
            )
        jdbc.update(
            """
            INSERT INTO company_industries(
                company_id,industry_id,is_primary,value_source,confirmed_by_account_id,confirmed_at,version,created_at,updated_at
            ) VALUES (?,?,FALSE,'USER_CONFIRMED',?,?,1,?,?)
            """.trimIndent(),
            sourceCompanyId,
            industryId,
            sourceAccountId,
            NOW.minusDays(2),
            NOW.minusDays(2),
            NOW.minusDays(2),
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
                    NOW.minusDays(2),
                    sourcePositionId,
                    sourceMembershipId,
                    NOW.minusDays(3),
                    NOW.minusDays(2),
                    NOW.minusDays(2),
                ),
            )
        jdbc.update(
            "INSERT INTO company_membership_request_applied_permissions(request_id,permission_code,created_at) VALUES (?,'COMPANY_INFORMATION_VIEW',?)",
            requestId,
            NOW.minusDays(2),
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
                    NOW.plusDays(1),
                    NOW.minusMinutes(1),
                    NOW.minusDays(1),
                    NOW.minusMinutes(1),
                    NOW.minusMinutes(1),
                ),
            )
        jdbc.update(
            "INSERT INTO company_membership_invitation_permissions(invitation_id,permission_code,created_at) VALUES (?,'COMPANY_INFORMATION_VIEW',?)",
            invitationId,
            NOW.minusDays(1),
        )
        jdbc.update(
            "INSERT INTO company_membership_invitation_mail_deliveries(invitation_id,delivery_version,status,requested_at) VALUES (?,1,'PENDING',?)",
            invitationId,
            NOW.minusDays(1),
        )
        jdbc.update(
            "INSERT INTO company_membership_invitation_handoffs(handoff_digest,invitation_id,invitation_delivery_version,expires_at,created_at) VALUES (?,?,1,?,?)",
            "e".repeat(64),
            invitationId,
            NOW.plusHours(1),
            NOW.minusDays(1),
        )
    }

    private fun insertDocument(
        sourceCompanyId: Long,
        sourceAccountId: Long,
        caseId: Long,
        status: String,
    ) {
        val documentId = UUID.randomUUID()
        when (status) {
            "PURGED" ->
                jdbc.update(
                    """
                    INSERT INTO company_documents(
                        id,document_type,owner_account_id,company_id,status,deleted_at,purge_after,purged_at,
                        company_merge_cleanup_case_id,created_at,updated_at
                    ) VALUES (?,'BUSINESS_REGISTRATION',?,?,'PURGED',?,?,?,?,?,?)
                    """.trimIndent(),
                    documentId,
                    sourceAccountId,
                    sourceCompanyId,
                    NOW.minusMinutes(2),
                    NOW.minusMinutes(2),
                    NOW.minusMinutes(1),
                    caseId,
                    NOW.minusDays(2),
                    NOW.minusMinutes(1),
                )
            "PROCESSING" ->
                jdbc.update(
                    """
                    INSERT INTO company_documents(
                        id,document_type,owner_account_id,company_id,status,deleted_at,purge_after,purge_state,
                        purge_attempt_count,purge_lease_owner,purge_lease_until,purge_last_started_at,
                        company_merge_cleanup_case_id,created_at,updated_at
                    ) VALUES (?,'BUSINESS_REGISTRATION',?,?,'DELETED',?,?,'PROCESSING',1,?,?,?,?,?,?)
                    """.trimIndent(),
                    documentId,
                    sourceAccountId,
                    sourceCompanyId,
                    NOW.minusMinutes(2),
                    NOW.minusMinutes(2),
                    UUID.randomUUID(),
                    NOW.plusMinutes(30),
                    NOW.minusMinutes(1),
                    caseId,
                    NOW.minusDays(2),
                    NOW.minusMinutes(1),
                )
        }
    }

    private fun insertCompany(
        status: String,
        name: String,
        deletedAt: OffsetDateTime?,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(
                    type, company_name, business_number, representative_name, verification_status, deleted_at
                ) VALUES ('CONSTRUCTION',?,?,?,?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                name,
                BUSINESS_NUMBER,
                "대표자".takeUnless { status == "UNVERIFIED" },
                status,
                deletedAt,
            ),
        )

    private fun insertPosition(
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

    private fun insertAccount(
        email: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,name,status) VALUES (?,?,'ACTIVE') RETURNING id",
                Long::class.java,
                email,
                name,
            ),
        )

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        positionId: Long,
        preset: CompanyPermissionPreset,
    ) = memberships.insert(
        CompanyMembershipInsertCommand(
            accountId,
            companyId,
            positionId,
            CompanyPermissionPresetRegistry.permissionsFor(preset),
            NOW.minusDays(8),
            NOW.minusDays(8),
        ),
    )

    private fun claim(claimedAt: OffsetDateTime) = requireNotNull(persistence.claimNext(claimCommand(claimedAt)))

    private fun claimCommand(
        claimedAt: OffsetDateTime,
        leaseOwner: UUID = UUID.randomUUID(),
    ) = ClaimCompanyMergeCleanupCommand(leaseOwner, claimedAt, claimedAt.plusMinutes(5))

    private fun timestamp(
        sql: String,
        vararg arguments: Any,
    ): OffsetDateTime = requireNotNull(jdbc.queryForObject(sql, OffsetDateTime::class.java, *arguments))

    private data class Fixture(
        val caseId: Long,
        val sourceCompanyId: Long,
        val sourceAccountId: Long,
        val sourceMembershipId: Long,
    )

    private companion object {
        const val BUSINESS_NUMBER = "4400000001"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
