package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupResult
import kr.co.mate.mate_api.domain.companymerge.FinalizedCompanyMergeCleanupFailure
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class FinalizedCompanyMergeCleanupPreparationTest : FinalizedCompanyMergeCleanupFixture() {
    @Autowired private lateinit var preparation: FinalizedCompanyMergeCleanupPreparationWriter

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies,accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `문서 예약은 source 상세만 비우고 성공 계정 소속 target와 문서 진행중 lease를 보존한다`() {
        val f = finalized()
        val doc = insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first)
        makeProcessing(doc)
        jdbc.update(
            "UPDATE companies SET representative_name='원본',website='https://example.com',preferred_bid_notice_amount_range='ANY' WHERE id=?",
            f.sourceCompanyId,
        )
        val claim = processingClaim(f)
        val preserved = preserved(f.targetCompanyId)
        val beforeDoc = rows("company_documents").single()
        assertThat(preparation.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        assertThat(preserved(f.targetCompanyId)).isEqualTo(preserved)
        val afterDoc = rows("company_documents").single()
        for (field in listOf("purge_state", "purge_attempt_count", "purge_lease_owner", "purge_lease_until", "purge_last_started_at")) {
            assertThat(afterDoc[field]).isEqualTo(beforeDoc[field])
        }
        val company = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", f.sourceCompanyId)
        assertThat(company["website"]).isNull()
        assertThat(company["representative_name"]).isNull()
        assertThat(company["preferred_bid_notice_amount_range"]).isNull()
        assertThat(company["deleted_at"]).isNotNull()
        val after = snapshot()
        assertThat(preparation.prepare(claim, now.plusSeconds(1))).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        assertThat(snapshot()).isEqualTo(after)
    }

    @ParameterizedTest
    @ValueSource(strings = ["MEMBERSHIP", "IDENTITY", "VERIFIED", "OTHER_DOCUMENT_OWNER"])
    fun `현재 보호 사용 흔적은 상세와 문서 예약 전체를 막는다`(kind: String) {
        val f = finalized()
        val doc = insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first)
        val claim = processingClaim(f)
        val expected =
            when (kind) {
                "MEMBERSHIP" -> {
                    val actor = insertAccount("${UUID.randomUUID()}@example.com")
                    jdbc.update(
                        "INSERT INTO company_memberships(account_id,company_id,position_id,status,joined_at,created_at,updated_at) VALUES (?,?,?,'ACTIVE',?,?,?)",
                        actor,
                        f.sourceCompanyId,
                        f.sourcePositionId,
                        now,
                        now,
                        now,
                    )
                    FinalizedCompanyMergeCleanupFailure.ACTIVE_MEMBERSHIP
                }
                "IDENTITY" -> {
                    jdbc.update(
                        "UPDATE business_identities SET unverified_company_id=? WHERE verified_company_id=?",
                        f.sourceCompanyId,
                        f.targetCompanyId,
                    )
                    FinalizedCompanyMergeCleanupFailure.PROTECTED_IDENTITY
                }
                "VERIFIED" -> {
                    jdbc.update(
                        "UPDATE companies SET verification_status='VERIFIED',opening_date='2000-01-01',representative_name='원본',verified_at=?,verified_by_document_version_id=? WHERE id=?",
                        now,
                        doc.versionId,
                        f.sourceCompanyId,
                    )
                    FinalizedCompanyMergeCleanupFailure.INELIGIBLE_SOURCE
                }
                else -> {
                    val other = finalized()
                    makeProcessing(doc)
                    jdbc.update(
                        "UPDATE company_documents SET company_merge_cleanup_case_id=?,purge_after=deleted_at WHERE id=?",
                        other.caseId,
                        doc.id,
                    )
                    FinalizedCompanyMergeCleanupFailure.OTHER_CLEANUP
                }
            }
        val before = snapshot()
        assertThat(preparation.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Deferred(expected))
        assertThat(snapshot()).isEqualTo(before)
    }

    @ParameterizedTest
    @ValueSource(strings = ["COMPANY", "IDENTITY", "CURRENT_TO_PROMOTION", "PROMOTION_TO_CURRENT", "UNOWNED"])
    fun `원본 version 또는 세 저장위치의 교차소유는 문서와 회사 변경 전체를 막는다`(kind: String) {
        val f = finalized()
        val source = insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first)
        val target = insertDocument(f.targetCompanyId.takeUnless { kind == "UNOWNED" }, f.reviewerAccountId)
        val claim = processingClaim(f)
        when (kind) {
            "COMPANY" ->
                jdbc.update(
                    "UPDATE companies SET verification_status='VERIFIED',opening_date='2000-01-01',verified_at=?,verified_by_document_version_id=? WHERE id=?",
                    now,
                    source.versionId,
                    f.targetCompanyId,
                )
            "IDENTITY" ->
                jdbc.update(
                    "UPDATE business_identities SET verified_at=?,verified_document_version_id=? WHERE verified_company_id=?",
                    now,
                    source.versionId,
                    f.targetCompanyId,
                )
            "CURRENT_TO_PROMOTION", "UNOWNED" -> promotion(target, key = source.managedKey)
            "PROMOTION_TO_CURRENT" -> promotion(source, key = target.managedKey)
            else ->
                jdbc.update(
                    "UPDATE company_document_versions SET quarantine_storage_key=? WHERE id=?",
                    source.quarantineKey,
                    target.versionId,
                )
        }
        val before = snapshot()
        assertThat(
            preparation.prepare(claim, now),
        ).isEqualTo(FinalizedCompanyMergeCleanupResult.Deferred(FinalizedCompanyMergeCleanupFailure.PROTECTED_DOCUMENT))
        assertThat(snapshot()).isEqualTo(before)
    }

    @Test
    fun `quarantine 저장위치는 DB가 문서와 version 경계를 강제한다`() {
        val f = finalized()
        val source = insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first)
        val target = insertDocument(f.targetCompanyId, f.reviewerAccountId)
        val before = snapshot()
        assertThatThrownBy {
            jdbc.update("UPDATE company_document_versions SET quarantine_storage_key=? WHERE id=?", source.quarantineKey, target.versionId)
        }.rootCause().hasMessageContaining("chk_company_document_versions_quarantine_storage")
        assertThat(snapshot()).isEqualTo(before)
    }

    @Test
    fun `다른 bucket의 같은 key는 보호 충돌로 오판하지 않는다`() {
        val f = finalized()
        val source = insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first)
        val target = insertDocument(f.targetCompanyId, f.reviewerAccountId)
        promotion(target, bucket = "another-bucket", key = source.managedKey)
        assertThat(preparation.prepare(processingClaim(f), now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
    }

    @Test
    fun `보호된 진행중 문서 claim은 취소하지 않고 별도 사유로 보류한다`() {
        val f = finalized()
        val source = insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first)
        val target = insertDocument(f.targetCompanyId, f.reviewerAccountId)
        makeProcessing(source)
        promotion(target, key = source.managedKey)
        val claim = processingClaim(f)
        val before = snapshot()
        assertThat(
            preparation.prepare(claim, now),
        ).isEqualTo(FinalizedCompanyMergeCleanupResult.Deferred(FinalizedCompanyMergeCleanupFailure.PURGE_ALREADY_IN_FLIGHT))
        assertThat(snapshot()).isEqualTo(before)
    }

    @Test
    fun `예약후 생긴 보호 참조도 재검사하고 선행 시각이 lease 끝이면 쓰기 없이 거절한다`() {
        val f = finalized()
        val source = insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first)
        val target = insertDocument(f.targetCompanyId, f.reviewerAccountId)
        val claim = processingClaim(f)
        assertThat(preparation.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
        promotion(target, key = source.managedKey)
        val before = snapshot()
        assertThat(
            preparation.prepare(claim, now),
        ).isEqualTo(FinalizedCompanyMergeCleanupResult.Deferred(FinalizedCompanyMergeCleanupFailure.PROTECTED_DOCUMENT))
        assertThat(snapshot()).isEqualTo(before)
        jdbc.update("UPDATE companies SET updated_at=? WHERE id=?", claim.leaseUntil, f.sourceCompanyId)
        val later = snapshot()
        assertThat(preparation.prepare(claim, now)).isEqualTo(FinalizedCompanyMergeCleanupResult.LostLease)
        assertThat(snapshot()).isEqualTo(later)
    }

    @Test
    fun `문서에서 회사로 잠그는 worker와 경합하면 NOWAIT가 전체 준비를 rollback한다`() {
        val f = finalized()
        val doc = insertDocument(f.sourceCompanyId, f.sourceAccounts.first().first)
        val claim = processingClaim(f)
        val locked = CountDownLatch(1)
        val continueWorker = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        val before = snapshot()
        try {
            val future =
                executor.submit {
                    TransactionTemplate(fixtureTransactions).executeWithoutResult {
                        jdbc.queryForList("SELECT id FROM company_documents WHERE id=? FOR UPDATE", doc.id)
                        locked.countDown()
                        check(continueWorker.await(10, TimeUnit.SECONDS))
                        jdbc.queryForList("SELECT id FROM companies WHERE id=? FOR UPDATE", f.sourceCompanyId)
                    }
                }
            check(locked.await(10, TimeUnit.SECONDS))
            assertThatThrownBy { preparation.prepare(claim, now) }
                .isInstanceOf(RuntimeException::class.java)
                .rootCause()
                .hasMessageContaining("could not obtain lock")
            continueWorker.countDown()
            future.get(10, TimeUnit.SECONDS)
            assertThat(snapshot()).isEqualTo(before)
        } finally {
            continueWorker.countDown()
            executor.shutdownNow()
        }
    }

    private fun preserved(targetId: Long): Map<String, Any> =
        listOf(
            "accounts",
            "company_memberships",
            "company_membership_permissions",
            "company_positions",
            "company_merge_cases",
            "company_merge_member_decisions",
        ).associateWith { rows(it) } + ("target" to jdbc.queryForMap("SELECT * FROM companies WHERE id=?", targetId))

    private fun snapshot(): Map<String, List<Map<String, Any?>>> =
        listOf(
            "companies",
            "company_merge_cases",
            "company_merge_finalized_cleanup_jobs",
            "company_documents",
            "company_document_versions",
            "company_document_managed_promotions",
            "company_memberships",
            "business_identities",
        ).associateWith {
            rows(it)
        }
}
