package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileDataStatusReadPort
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyProfileDataStatusPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyProfileDataStatusReadPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `취소된 run을 건너뛰고 가장 최근 재조회 run의 단계 상태를 읽는다`() {
        val accountId = insertAccount()
        val companyId = insertCompany().id
        val completedRunId = insertRefreshRun(companyId, accountId, "COMPLETED", NOW.minusMinutes(30))
        insertTerminalStep(completedRunId, "NARA_REGISTERED_INDUSTRIES", "SUCCESS")
        insertTerminalStep(completedRunId, "G2B_CAPABILITY_REPORT", "PERMANENT_FAILURE")
        insertTerminalStep(completedRunId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE", "NO_DATA")
        // 단계를 넣지 않은 run이 잘못 선택되면 빈 map이 나와 구분된다.
        insertRefreshRun(companyId, accountId, "CANCELLED", NOW.minusMinutes(10))
        insertRefreshRun(insertCompany().id, accountId, "COMPLETED", NOW.minusMinutes(5))

        assertThat(port.findLatestCollectionStepStatuses(companyId)).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                StepType.NARA_REGISTERED_INDUSTRIES to StepStatus.SUCCESS,
                StepType.G2B_CAPABILITY_REPORT to StepStatus.PERMANENT_FAILURE,
                StepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE to StepStatus.NO_DATA,
            ),
        )
        assertThat(port.findLatestCollectionStepStatuses(insertCompany().id)).isEmpty()
    }

    @Test
    fun `진행 중인 run이 가장 최근이면 그 run의 단계 상태를 읽는다`() {
        val accountId = insertAccount()
        val companyId = insertCompany().id
        insertTerminalStep(insertRefreshRun(companyId, accountId, "COMPLETED", NOW.minusMinutes(30)), "G2B_CAPABILITY_REPORT", "NO_DATA")
        insertPendingStep(insertRefreshRun(companyId, accountId, "PENDING", NOW.minusMinutes(1)), "G2B_CAPABILITY_REPORT")

        assertThat(port.findLatestCollectionStepStatuses(companyId)).containsExactlyEntriesOf(
            mapOf(StepType.G2B_CAPABILITY_REPORT to StepStatus.PENDING),
        )
    }

    @Test
    fun `사업자번호를 정정하기 전 예전 번호로 끝난 재조회 run은 고르지 않는다`() {
        val company = insertCompany()
        val oldRunId = insertRefreshRun(company.id, insertAccount(), "COMPLETED", NOW.minusMinutes(30))
        insertTerminalStep(oldRunId, "G2B_CAPABILITY_REPORT", "NO_DATA")
        val correctedNumber = nextBusinessNumber()
        jdbc.update(INSERT_IDENTITY, correctedNumber, NOW, NOW)
        jdbc.update("UPDATE companies SET business_number = ? WHERE id = ?", correctedNumber, company.id)

        assertThat(port.findLatestCollectionStepStatuses(company.id)).isEmpty()
    }

    @Test
    fun `미인증 등록에 쓴 가입 수집 run도 재조회 run과 함께 가장 최근 것을 고른다`() {
        val accountId = insertAccount()
        val company = insertCompany()
        val olderRefreshRunId = insertRefreshRun(company.id, accountId, "COMPLETED", NOW.minusMinutes(40))
        insertTerminalStep(olderRefreshRunId, "G2B_CAPABILITY_REPORT", "PERMANENT_FAILURE")
        val connectionId = insertConnection(accountId, company.businessNumber, "CLAIMED")
        insertPendingStep(insertSignupRun(connectionId, accountId, NOW.minusMinutes(20)), "G2B_CAPABILITY_REPORT")
        val membershipId = jdbc.insertCompanyMembershipFixture(accountId, company.id, "ADMIN", "ACTIVE", NOW)
        val requestKey = UUID.randomUUID()
        val bn = company.businessNumber
        jdbc.update(INSERT_UNVERIFIED_REQUEST, accountId, requestKey, "c".repeat(64), connectionId, bn, company.id, membershipId, NOW, NOW)
        // 같은 번호의 다른 계정 가입 수집은 이 회사 등록에 쓰이지 않았으므로 더 최근이어도 고르지 않는다.
        val otherAccountId = insertAccount()
        val otherConnectionId = insertConnection(otherAccountId, company.businessNumber, "ACTIVE")
        insertPendingStep(insertSignupRun(otherConnectionId, otherAccountId, NOW.minusMinutes(10)), "NARA_REGISTERED_INDUSTRIES")

        assertThat(port.findLatestCollectionStepStatuses(company.id)).containsExactlyEntriesOf(
            mapOf(StepType.G2B_CAPABILITY_REPORT to StepStatus.PENDING),
        )

        insertTerminalStep(insertRefreshRun(company.id, accountId, "COMPLETED", NOW.minusMinutes(5)), "G2B_CAPABILITY_REPORT", "NO_DATA")

        assertThat(port.findLatestCollectionStepStatuses(company.id)).containsExactlyEntriesOf(
            mapOf(StepType.G2B_CAPABILITY_REPORT to StepStatus.NO_DATA),
        )
    }

    @Test
    fun `인증 등록한 계정이 등록에 쓴 가입 수집 run의 단계 상태를 읽는다`() {
        val accountId = insertAccount()
        val company = insertCompany()
        val signupRunId = insertSignupRun(insertConnection(accountId, company.businessNumber, "CLAIMED"), accountId, NOW.minusMinutes(20))
        insertTerminalStep(signupRunId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE", "PERMANENT_FAILURE")
        val membershipId = jdbc.insertCompanyMembershipFixture(accountId, company.id, "ADMIN", "ACTIVE", NOW)
        // 인증 등록 요청 행은 증명서·검증 결과를 참조하지만 이 조회는 계정·사업자번호·회사만 본다.
        // 그래서 이 transaction 안에서만 참조 검사를 끄고 넣는다(테스트 rollback과 함께 원래대로 돌아간다).
        jdbc.execute("SET LOCAL session_replication_role = replica")
        val (key, proposal, document) = List(3) { UUID.randomUUID() }
        val version = UUID.randomUUID()
        val (bn, digest) = company.businessNumber to "d".repeat(64)
        jdbc.update(INSERT_VERIFIED_REQUEST, accountId, key, digest, proposal, document, version, bn, company.id, membershipId, NOW, NOW)
        jdbc.execute("SET LOCAL session_replication_role = origin")

        assertThat(port.findLatestCollectionStepStatuses(company.id)).containsExactlyEntriesOf(
            mapOf(StepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE to StepStatus.PERMANENT_FAILURE),
        )
    }

    @Test
    fun `결정할 수 있는 제안의 PENDING 항목 종류만 읽는다`() {
        val accountId = insertAccount()
        val companyId = insertCompany().id
        val otherCompanyId = insertCompany().id
        val proposalId = insertProposal(companyId)
        insertCapabilityItem(proposalId, companyId)
        jdbc.update(INSERT_REJECTED_CERTIFICATION_ITEM, UUID.randomUUID(), proposalId, companyId, "b".repeat(64), accountId, NOW, NOW, NOW)
        insertCapabilityItem(insertProposal(otherCompanyId), otherCompanyId)

        assertThat(port.findPendingProposalFieldTypes(companyId)).containsExactly(CompanyProfileProposalFieldType.CAPABILITY_AMOUNT)
        assertThat(port.findPendingProposalFieldTypes(insertCompany().id)).isEmpty()
    }

    /** 끝난 run(COMPLETED·CANCELLED)은 2분 뒤 끝난 것으로, PENDING run은 시작 전으로 넣는다. */
    private fun insertRefreshRun(
        companyId: Long,
        accountId: Long,
        status: String,
        createdAt: OffsetDateTime,
    ): UUID {
        val runId = UUID.randomUUID()
        val pending = status == "PENDING"
        val completedAt = createdAt.takeIf { pending } ?: createdAt.plusMinutes(2)
        val startedAt = createdAt.plusSeconds(1).takeIf { status == "COMPLETED" }
        val completedSteps = if (pending) 0 else 3
        val endedAt = completedAt.takeUnless { pending }
        jdbc.update(INSERT_REFRESH_RUN, runId, companyId, accountId, status, completedSteps, startedAt, endedAt, createdAt, completedAt)
        return runId
    }

    /** 가입 수집 run은 연결에 묶이고 사업자번호는 연결에서 채워진다. 진행 중으로 두어 단계 상태를 그대로 보여 준다. */
    private fun insertSignupRun(
        connectionId: UUID,
        accountId: Long,
        createdAt: OffsetDateTime,
    ): UUID = UUID.randomUUID().also { jdbc.update(INSERT_SIGNUP_RUN, it, connectionId, accountId, createdAt, createdAt) }

    private fun insertPendingStep(
        runId: UUID,
        type: String,
    ) {
        jdbc.update(INSERT_PENDING_STEP, UUID.randomUUID(), runId, type, NOW, NOW, NOW)
    }

    private fun insertTerminalStep(
        runId: UUID,
        type: String,
        status: String,
    ) {
        val failureCategory = "SYNTHETIC_FAILURE".takeIf { status in setOf("PERMANENT_FAILURE", "IDENTITY_MISMATCH") }
        val attemptedAt = NOW.minusSeconds(1)
        val createdAt = NOW.minusSeconds(2)
        jdbc.update(INSERT_TERMINAL_STEP, UUID.randomUUID(), runId, type, status, attemptedAt, failureCategory, NOW, createdAt, NOW)
    }

    private fun insertConnection(
        accountId: Long,
        businessNumber: String,
        status: String,
    ): UUID {
        val connectionId = UUID.randomUUID()
        val connectedAt = NOW.minusHours(2)
        val claimedAt = connectedAt.plusMinutes(1).takeIf { status == "CLAIMED" }
        val updatedAt = claimedAt ?: connectedAt
        jdbc.update(INSERT_CONNECTION, connectionId, accountId, businessNumber, status, connectedAt, claimedAt, connectedAt, updatedAt)
        return connectionId
    }

    private fun insertProposal(companyId: Long): UUID {
        val snapshotId = UUID.randomUUID()
        val digest = snapshotId.toString().replace("-", "").repeat(2)
        jdbc.update(INSERT_SNAPSHOT, snapshotId, "data-status-$snapshotId", LocalDate.of(2026, 8, 14), digest, NOW, NOW, NOW, NOW, NOW)
        return UUID.randomUUID().also { jdbc.update(INSERT_PROPOSAL, it, companyId, snapshotId, NOW, NOW, NOW) }
    }

    private fun insertCapabilityItem(
        proposalId: UUID,
        companyId: Long,
    ) {
        val industryId = requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        jdbc.update(INSERT_CAPABILITY_ITEM, UUID.randomUUID(), proposalId, companyId, "a".repeat(64), industryId, "토공사업", NOW, NOW)
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "data-status-${UUID.randomUUID()}@example.com",
            ),
        )

    private data class InsertedCompany(
        val id: Long,
        val businessNumber: String,
    )

    /** run의 사업자번호는 회사·연결에서 채워지고 사업자 식별 정보를 참조하므로 식별 정보를 함께 만든다. */
    private fun insertCompany(): InsertedCompany {
        val businessNumber = nextBusinessNumber()
        jdbc.update(INSERT_IDENTITY, businessNumber, NOW, NOW)
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                        "VALUES ('CONSTRUCTION','data-status',?,'representative','LEGACY') RETURNING id",
                    Long::class.java,
                    businessNumber,
                ),
            )
        return InsertedCompany(companyId, businessNumber)
    }

    private fun nextBusinessNumber(): String {
        val base =
            UUID
                .randomUUID()
                .mostSignificantBits
                .toULong()
                .toString()
                .takeLast(9)
                .padStart(9, '1')
        val weights = intArrayOf(1, 3, 7, 1, 3, 7, 1, 3, 5)
        val sum = base.indices.sumOf { (base[it] - '0') * weights[it] } + ((base[8] - '0') * 5 / 10)
        return base + ((10 - sum % 10) % 10)
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC).minusHours(1)

        const val INSERT_IDENTITY =
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)"
        const val INSERT_REFRESH_RUN =
            "INSERT INTO company_profile_enrichment_runs(id,company_id,requested_by_account_id,trigger_type,status,total_steps," +
                "completed_steps,started_at,completed_at,created_at,updated_at) VALUES (?,?,?,'ADMIN_REFRESH',?,3,?,?,?,?,?)"
        const val INSERT_SIGNUP_RUN =
            "INSERT INTO company_profile_enrichment_runs(id,account_business_connection_id,requested_by_account_id,trigger_type," +
                "status,total_steps,completed_steps,started_at,created_at,updated_at) VALUES (?,?,?,'SIGNUP','PENDING',3,0,NULL,?,?)"
        const val INSERT_PENDING_STEP =
            "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,next_attempt_at," +
                "created_at,updated_at) VALUES (?,?,?,'PENDING',0,?,?,?)"
        const val INSERT_TERMINAL_STEP =
            "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,last_attempt_started_at," +
                "last_failure_category,completed_at,created_at,updated_at) VALUES (?,?,?,?,1,?,?,?,?,?)"
        const val INSERT_CONNECTION =
            "INSERT INTO account_business_connections(id,account_id,business_number,status,source,connected_at,claimed_at," +
                "created_at,updated_at) VALUES (?,?,?,?,'NUMBER_ONLY',?,?,?,?)"
        const val INSERT_UNVERIFIED_REQUEST =
            "INSERT INTO unverified_company_registration_requests(account_id,idempotency_key,request_digest,connection_id," +
                "business_number,company_id,membership_id,created_at,completed_at) VALUES (?,?,?,?,?,?,?,?,?)"
        const val INSERT_VERIFIED_REQUEST =
            "INSERT INTO company_registration_requests(account_id,idempotency_key,request_digest,proposal_id,proposal_revision," +
                "document_id,version_id,business_number,selected_primary_industry_id,primary_industry_source,company_id,membership_id," +
                "registration_mode,created_at,completed_at) VALUES (?,?,?,?,1,?,?,?,1,'NARA_ECHO',?,?,'CREATED',?,?)"
        const val INSERT_SNAPSHOT =
            "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename," +
                "content_sha256,status,total_row_count,success_row_count,company_count,uploaded_at,processing_started_at," +
                "processed_at,created_at,updated_at) VALUES (?,'G2B_REPORT',?,?,'synthetic.tsv',?,'PROCESSED',1,1,1,?,?,?,?,?)"
        const val INSERT_PROPOSAL =
            "INSERT INTO company_profile_change_proposals(id,company_id,source_snapshot_id,status,version,detected_at," +
                "created_at,updated_at,source_type) VALUES (?,?,?,'PENDING',1,?,?,?,'G2B_REPORT')"
        const val INSERT_CAPABILITY_ITEM =
            "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                "display_industry_id,normalized_source_name,before_amount_krw,before_representative_license," +
                "expected_target_version,status,created_at,updated_at,version) " +
                "VALUES (?,?,?,'CAPABILITY_AMOUNT','REMOVE',?,?,?,500,TRUE,1,'PENDING',?,?,1)"
        const val INSERT_REJECTED_CERTIFICATION_ITEM =
            "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                "certification_type,before_certification_status,expected_target_version,status,decided_by_account_id,decided_at," +
                "created_at,updated_at,version) " +
                "VALUES (?,?,?,'PUBLIC_CERTIFICATION','REMOVE',?,'WOMEN_OWNED','YES',1,'REJECTED',?,?,?,?,1)"
    }
}

private typealias StepType = CompanyProfileEnrichmentStepType
private typealias StepStatus = CompanyProfileEnrichmentStepStatus
