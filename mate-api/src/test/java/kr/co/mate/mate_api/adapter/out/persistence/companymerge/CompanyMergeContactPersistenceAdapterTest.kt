package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCommandPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeContactPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeContactPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeExpiryPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.RejectCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.SubmitCompanyMergeContactPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistencePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeContactPersistenceAdapterTest {
    @Autowired private lateinit var contacts: CompanyMergeContactPersistencePort

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var review: CompanyMergeCommandPersistencePort

    @Autowired private lateinit var disputes: CompanyRegistrationDisputeDecisionPersistencePort

    @Autowired private lateinit var expiry: CompanyMergeExpiryPersistencePort

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @ParameterizedTest
    @ValueSource(longs = [-1000, 0])
    fun `lagging appeal uses stored lower bound and cannot cross fixed deadline`(nanos: Long) {
        val f = insertFixture(rejected = true, revision = 3L)
        jdbc.update(
            "INSERT INTO company_membership_permissions(membership_id,permission_code,created_at) VALUES (?,?,?)",
            f.sourceMembershipId,
            CompanyPermission.COMPANY_APPEAL_SUBMIT.name,
            NOW,
        )
        val due = jdbc.queryForObject("SELECT appeal_due_at FROM company_merge_cases WHERE id=?", OffsetDateTime::class.java, f.caseId)!!
        jdbc.update("UPDATE company_merge_cases SET updated_at=? WHERE id=?", due.plusNanos(nanos), f.caseId)
        val before = jdbc.queryForMap("SELECT * FROM company_merge_cases WHERE id=?", f.caseId)
        val result = contacts.submit(command(f, CompanyMergeContactType.APPEAL, 3L).copy(now = NOW.minusDays(2)))
        if (nanos == 0L) {
            assertThat(result).isEqualTo(CompanyMergeContactPersistenceOutcome.StateConflict)
            assertThat(jdbc.queryForMap("SELECT * FROM company_merge_cases WHERE id=?", f.caseId)).isEqualTo(before)
        } else {
            assertThat(result).isEqualTo(CompanyMergeContactPersistenceOutcome.Success(f.caseId, 4L))
            assertThat(
                jdbc.queryForObject("SELECT appeal_submitted_at FROM company_merge_cases WHERE id=?", OffsetDateTime::class.java, f.caseId),
            ).isEqualTo(due.plusNanos(nanos))
        }
        assertThat(
            jdbc.queryForObject("SELECT appeal_due_at FROM company_merge_cases WHERE id=?", OffsetDateTime::class.java, f.caseId),
        ).isEqualTo(due)
    }

    @Test
    fun `이의제기는 revision을 올리고 같은 요청은 현재 revision으로 replay한다`() {
        val fixture = insertFixture(rejected = true, revision = 3L)
        jdbc.update(
            "INSERT INTO company_membership_permissions(membership_id,permission_code,created_at) VALUES (?,?,?)",
            fixture.sourceMembershipId,
            CompanyPermission.COMPANY_APPEAL_SUBMIT.name,
            NOW,
        )
        val command = command(fixture, CompanyMergeContactType.APPEAL, expectedRevision = 3L)

        assertThat(contacts.submit(command)).isEqualTo(CompanyMergeContactPersistenceOutcome.Success(fixture.caseId, 4L))
        assertThat(contacts.submit(command)).isEqualTo(CompanyMergeContactPersistenceOutcome.Success(fixture.caseId, 4L))
        assertThat(
            contacts.submit(command.copy(requestHash = "b".repeat(64), message = "다른 내용")),
        ).isEqualTo(CompanyMergeContactPersistenceOutcome.RequestConflict)
        assertThat(jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, fixture.caseId))
            .isEqualTo("APPEAL_SUBMITTED")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_contacts WHERE case_id=?", Int::class.java, fixture.caseId))
            .isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM account_notifications WHERE account_id=? AND type='COMPANY_MERGE_APPEAL_RECEIVED'",
                Int::class.java,
                fixture.reviewerAccountId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `문의는 unrelated revision이 변해도 저장하고 실제 revision을 반환한다`() {
        val fixture = insertFixture(rejected = false, revision = 5L)

        val result = contacts.submit(command(fixture, CompanyMergeContactType.INQUIRY, expectedRevision = 1L))

        assertThat(result).isEqualTo(CompanyMergeContactPersistenceOutcome.Success(fixture.caseId, 5L))
        assertThat(jdbc.queryForObject("SELECT revision FROM company_merge_cases WHERE id=?", Long::class.java, fixture.caseId))
            .isEqualTo(5L)
        assertThat(jdbc.queryForObject("SELECT type FROM company_merge_contacts WHERE case_id=?", String::class.java, fixture.caseId))
            .isEqualTo("INQUIRY")
    }

    @Test
    fun `이의제기 권한이 없으면 case와 contact와 알림을 바꾸지 않는다`() {
        val fixture = insertFixture(rejected = true, revision = 3L)

        val result = contacts.submit(command(fixture, CompanyMergeContactType.APPEAL, expectedRevision = 3L))

        assertThat(result).isEqualTo(CompanyMergeContactPersistenceOutcome.Forbidden)
        assertThat(
            jdbc.queryForMap("SELECT status, revision FROM company_merge_cases WHERE id=?", fixture.caseId),
        ).containsEntry("status", "REJECTED").containsEntry("revision", 3L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_contacts WHERE case_id=?", Int::class.java, fixture.caseId))
            .isZero()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_notifications WHERE resource_id=?", Int::class.java, fixture.caseId))
            .isZero()
    }

    @Test
    fun `source 제안 거절의 운영 재검토 후 새 이의는 과거 replay와 분리되어 한 번 접수되고 삭제를 막는다`() {
        val fixture = insertFixture(rejected = true, revision = 3L)
        jdbc.update(
            "INSERT INTO company_membership_permissions(membership_id,permission_code,created_at) VALUES (?,?,?)",
            fixture.sourceMembershipId,
            CompanyPermission.COMPANY_APPEAL_SUBMIT.name,
            NOW,
        )
        jdbc.update(
            """
            UPDATE company_merge_cases SET
                proposed_by_account_id=?, proposed_by_membership_id=initiator_membership_id,
                proposed_at=?, proposal_response_due_at=?, proposal_response_decision='DECLINE',
                proposal_responded_by_account_id=?, proposal_responded_by_membership_id=?, proposal_responded_at=?,
                proposal_decline_reason='정보 불일치', rejected_by_account_id=?, rejection_origin='SOURCE_PROPOSAL_DECLINED'
            WHERE id=?
            """.trimIndent(),
            fixture.reviewerAccountId,
            NOW.minusDays(2),
            NOW.plusDays(5),
            fixture.sourceAccountId,
            fixture.sourceMembershipId,
            NOW.minusDays(1),
            fixture.sourceAccountId,
            fixture.caseId,
        )
        val first = command(fixture, CompanyMergeContactType.APPEAL, expectedRevision = 3L)
        assertThat(contacts.submit(first)).isEqualTo(CompanyMergeContactPersistenceOutcome.Success(fixture.caseId, 4L))
        val reopen =
            disputes.decide(
                CompanyRegistrationDisputeDecisionPersistenceCommand(
                    fixture.caseId,
                    4L,
                    UUID.randomUUID(),
                    "c".repeat(64),
                    CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW,
                    "회사에서 다시 검토해 주세요",
                    "재검토를 요청했습니다",
                    "admin:test",
                    null,
                    NOW.plusMinutes(1),
                ),
            )
        assertThat(reopen).isInstanceOf(CompanyRegistrationDisputeDecisionPersistenceOutcome.Success::class.java)
        assertThat(
            review.reject(
                RejectCompanyMergePersistenceCommand(
                    fixture.reviewerAccountId,
                    fixture.targetCompanyId,
                    fixture.caseId,
                    5L,
                    "재검토 후 거절",
                    now = NOW.plusMinutes(2),
                    appealDueAt = NOW.plusDays(3),
                ),
            ),
        ).isEqualTo(CompanyMergePersistenceOutcome.Success(fixture.caseId, 6L))

        // 과거 key의 성공 replay는 현재 거절을 새 이의제기로 바꾸거나 새 알림을 만들지 않는다.
        assertThat(contacts.submit(first)).isEqualTo(CompanyMergeContactPersistenceOutcome.Success(fixture.caseId, 6L))
        assertThat(jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, fixture.caseId))
            .isEqualTo("REJECTED")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_contacts WHERE case_id=?", Int::class.java, fixture.caseId))
            .isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM account_notifications WHERE resource_id=? AND type='COMPANY_MERGE_APPEAL_RECEIVED'",
                Int::class.java,
                fixture.caseId,
            ),
        ).isEqualTo(1)

        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val next = first.copy(expectedRevision = 6L, now = NOW.plusMinutes(3))
        try {
            val attempts =
                (1..2).map {
                    executor.submit(
                        Callable {
                            check(start.await(10, TimeUnit.SECONDS))
                            contacts.submit(next.copy(idempotencyKey = UUID.randomUUID()))
                        },
                    )
                }
            start.countDown()
            val results = attempts.map { it.get(15, TimeUnit.SECONDS) }
            assertThat(results.filterIsInstance<CompanyMergeContactPersistenceOutcome.Success>()).hasSize(1)
            assertThat(results).contains(CompanyMergeContactPersistenceOutcome.RevisionConflict)
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
        assertThat(jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, fixture.caseId))
            .isEqualTo("APPEAL_SUBMITTED")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_contacts WHERE case_id=?", Int::class.java, fixture.caseId))
            .isEqualTo(2)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM account_notifications WHERE resource_id=? AND type='COMPANY_MERGE_APPEAL_RECEIVED'",
                Int::class.java,
                fixture.caseId,
            ),
        ).isEqualTo(2)
        assertThat(
            jdbc.queryForObject(
                "SELECT proposal_response_decision FROM company_merge_cases WHERE id=?",
                String::class.java,
                fixture.caseId,
            ),
        ).isEqualTo("DECLINE")
        assertThat(expiry.expireNext(NOW.plusDays(4))).isFalse()
    }

    @Test
    fun `마감 후보를 읽고 잠금 대기한 worker는 먼저 접수된 이의제기를 다시 확인하여 삭제하지 않는다`() {
        val f = insertFixture(rejected = true, revision = 3L)
        jdbc.update(
            "INSERT INTO company_membership_permissions(membership_id,permission_code,created_at) VALUES (?,'COMPANY_APPEAL_SUBMIT',?)",
            f.sourceMembershipId,
            NOW,
        )
        val executor = Executors.newSingleThreadExecutor()
        var worker: java.util.concurrent.Future<Boolean>? = null
        try {
            TransactionTemplate(transactionManager).executeWithoutResult {
                jdbc.queryForObject("SELECT id FROM companies WHERE id=? FOR UPDATE", Long::class.java, f.sourceCompanyId)
                val owner = requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java))
                worker = executor.submit(Callable { expiry.expireNext(NOW.plusDays(2)) })
                // 후보 조회를 끝낸 worker가 실제 source 행 잠금에 대기하는 상태를 관찰한다.
                val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                var blocked = false
                while (!blocked && System.nanoTime() < limit) {
                    blocked =
                        jdbc.queryForObject(
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))",
                            Boolean::class.java,
                            owner,
                        ) ==
                        true
                    if (!blocked) Thread.sleep(20)
                }
                assertThat(blocked).describedAs("expiry worker reached the held source lock").isTrue()
                assertThat(
                    contacts.submit(
                        command(f, CompanyMergeContactType.APPEAL, expectedRevision = 3L).copy(now = NOW.plusDays(2).minusNanos(1000)),
                    ),
                ).isEqualTo(CompanyMergeContactPersistenceOutcome.Success(f.caseId, 4L))
            }
            assertThat(requireNotNull(worker).get(30, TimeUnit.SECONDS)).isFalse()
            assertThat(jdbc.queryForMap("SELECT status,revision FROM company_merge_cases WHERE id=?", f.caseId))
                .containsEntry("status", "APPEAL_SUBMITTED")
                .containsEntry("revision", 4L)
            assertThat(
                jdbc.queryForObject("SELECT deleted_at IS NULL FROM companies WHERE id=?", Boolean::class.java, f.sourceCompanyId),
            ).isTrue()
            assertThat(
                jdbc.queryForObject("SELECT count(*) FROM company_merge_cleanup_jobs WHERE case_id=?", Int::class.java, f.caseId),
            ).isZero()
        } finally {
            executor.shutdownNow()
        }
    }

    private fun command(
        fixture: Fixture,
        type: CompanyMergeContactType,
        expectedRevision: Long,
    ) = SubmitCompanyMergeContactPersistenceCommand(
        actorAccountId = fixture.sourceAccountId,
        sourceCompanyId = fixture.sourceCompanyId,
        caseId = fixture.caseId,
        expectedRevision = expectedRevision,
        type = type,
        idempotencyKey = UUID.fromString("00000000-0000-0000-0000-000000000001"),
        requestHash = "a".repeat(64),
        message = "확인해 주세요",
        now = NOW,
    )

    private fun insertFixture(
        rejected: Boolean,
        revision: Long,
    ): Fixture {
        val targetCompanyId = insertCompany("4200000001", "LEGACY", "인증 회사")
        val sourceCompanyId = insertCompany("4200000001", "UNVERIFIED", "기존 회사")
        val targetPosition = insertPosition(targetCompanyId, "REPRESENTATIVE", "대표자")
        val sourcePosition = insertPosition(sourceCompanyId, "CUSTOM", "사원")
        val reviewerAccountId = insertAccount("reviewer-contact@example.com", "검토자")
        val sourceAccountId = insertAccount("source-contact@example.com", "문의자")
        val reviewerMembership =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    reviewerAccountId,
                    targetCompanyId,
                    targetPosition,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                    NOW,
                    NOW,
                ),
            )
        val sourceMembership =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    sourceAccountId,
                    sourceCompanyId,
                    sourcePosition,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at) VALUES ('4200000001','VERIFIED',?,?,?,?)",
            targetCompanyId,
            sourceCompanyId,
            NOW.minusDays(10),
            NOW.minusDays(10),
        )
        val caseId =
            if (rejected) {
                requireNotNull(
                    jdbc.queryForObject(
                        """
                        INSERT INTO company_merge_cases(
                            business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                            initiator_membership_id,revision,decision_due_at,manual_settings_decision,rejected_by_account_id,
                            rejection_reason,rejected_at,appeal_due_at,created_at,updated_at
                        ) VALUES ('4200000001','CROSS_COMPANY','REJECTED',?,?,?,?,?,?,'SKIP',?,'정보 불일치',?,?,?,?) RETURNING id
                        """.trimIndent(),
                        Long::class.java,
                        targetCompanyId,
                        sourceCompanyId,
                        reviewerAccountId,
                        reviewerMembership.id,
                        revision,
                        NOW.minusDays(2),
                        reviewerAccountId,
                        NOW.minusDays(1),
                        NOW.plusDays(2),
                        NOW.minusDays(3),
                        NOW.minusDays(1),
                    ),
                )
            } else {
                requireNotNull(
                    jdbc.queryForObject(
                        """
                        INSERT INTO company_merge_cases(
                            business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                            initiator_membership_id,revision,decision_due_at,review_requested_by_account_id,
                            review_requested_by_membership_id,review_request_message,review_requested_at,manual_settings_decision,
                            created_at,updated_at
                        ) VALUES ('4200000001','CROSS_COMPANY','REVIEW_PENDING',?,?,?,?,?,?,?,?,?,?,'SKIP',?,?) RETURNING id
                        """.trimIndent(),
                        Long::class.java,
                        targetCompanyId,
                        sourceCompanyId,
                        reviewerAccountId,
                        reviewerMembership.id,
                        revision,
                        NOW.plusDays(2),
                        sourceAccountId,
                        sourceMembership.id,
                        "합치기 검토 중 문의",
                        NOW.minusDays(1),
                        NOW.minusDays(2),
                        NOW.minusDays(1),
                    ),
                )
            }
        return Fixture(caseId, targetCompanyId, sourceCompanyId, reviewerAccountId, sourceAccountId, sourceMembership.id)
    }

    private fun insertCompany(
        businessNumber: String,
        verificationStatus: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(
                    type, company_name, business_number, representative_name, verification_status
                ) VALUES ('CONSTRUCTION',?,?,?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                name,
                businessNumber,
                "대표자".takeUnless { verificationStatus == "UNVERIFIED" },
                verificationStatus,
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

    private data class Fixture(
        val caseId: Long,
        val targetCompanyId: Long,
        val sourceCompanyId: Long,
        val reviewerAccountId: Long,
        val sourceAccountId: Long,
        val sourceMembershipId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
