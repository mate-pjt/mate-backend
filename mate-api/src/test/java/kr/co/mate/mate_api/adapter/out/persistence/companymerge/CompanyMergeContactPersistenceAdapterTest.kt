package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeContactPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeContactPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.SubmitCompanyMergeContactPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeContactPersistenceAdapterTest {
    @Autowired private lateinit var contacts: CompanyMergeContactPersistencePort

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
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
