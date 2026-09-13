package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupPort
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupResult
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class FinalizedCompanyMergeOwnedTimeReaderTest : FinalizedCompanyMergeCleanupFixture() {
    @Autowired private lateinit var reader: FinalizedCompanyMergeOwnedTimeReader

    @Autowired private lateinit var cleanup: FinalizedCompanyMergeCleanupPort

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies,accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `source 소유 자료가 없으면 target과 별도 회사의 미래 수정은 시각을 만들지 않는다`() {
        val f = finalized()
        val other = finalized()
        val industry = jdbc.queryForObject("SELECT id FROM industries ORDER BY id LIMIT 1", Long::class.java)!!
        for (company in listOf(f.targetCompanyId, other.sourceCompanyId)) {
            jdbc.update(
                "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,version,created_at,updated_at) VALUES (?,?,false,'USER_CONFIRMED',1,?,?)",
                company,
                industry,
                now,
                now.plusDays(1),
            )
        }
        assertThat(latest(f.sourceCompanyId)).isNull()
    }

    @Test
    fun `종료 초대와 handoff 발생시각은 포함하고 미래 만료 기한은 제외한다`() {
        val f = finalized()
        val invitation = invitation(f)
        val consumedAt = now.plusMinutes(2)
        jdbc.update(
            "INSERT INTO company_membership_invitation_handoffs(handoff_digest,invitation_id,invitation_delivery_version,expires_at,consumed_at,created_at) VALUES (?,?,1,?,?,?)",
            "c".repeat(64),
            invitation,
            now.plusYears(2),
            consumedAt,
            now.minusHours(1),
        )
        assertThat(latest(f.sourceCompanyId)).isEqualTo(consumedAt)
        jdbc.update(
            "UPDATE company_membership_invitations SET canceled_at=?,completed_at=?,updated_at=? WHERE id=?",
            now.plusMinutes(3),
            now.plusMinutes(3),
            now.plusMinutes(3),
            invitation,
        )
        assertThat(latest(f.sourceCompanyId)).isEqualTo(now.plusMinutes(3))
    }

    @Test
    fun `company 컬럼 없는 provenance의 관찰시각은 부모 소유 범위로 제한한다`() {
        val f = finalized()
        certificationWithProvenance(f.sourceCompanyId, now.plusMinutes(1))
        certificationWithProvenance(f.targetCompanyId, now.plusYears(1))
        assertThat(latest(f.sourceCompanyId)).isEqualTo(now.plusMinutes(1))
    }

    @Test
    fun `prepare는 비동기 메일 행 잠금을 기다린 뒤 실제 완료시각을 하한에 포함한다`() {
        val f = finalized()
        val invitation = invitation(f)
        val claim = processingClaim(f)
        jdbc.update(
            "INSERT INTO company_membership_invitation_mail_deliveries(invitation_id,delivery_version,status,requested_at,claimed_at) VALUES (?,1,'SENDING',?,?)",
            invitation,
            now.minusMinutes(2),
            now.minusMinutes(1),
        )
        val mailPid = CompletableFuture<Int>()
        val preparePid = CompletableFuture<Int>()
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val mail =
                executor.submit {
                    TransactionTemplate(fixtureTransactions).executeWithoutResult {
                        jdbc.queryForMap(
                            "SELECT * FROM company_membership_invitation_mail_deliveries WHERE invitation_id=? AND delivery_version=1 FOR UPDATE",
                            invitation,
                        )
                        mailPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                        check(release.await(15, TimeUnit.SECONDS))
                        jdbc.update(
                            "UPDATE company_membership_invitation_mail_deliveries SET status='SENT',sent_at=? WHERE invitation_id=? AND delivery_version=1",
                            now.plusMinutes(1),
                            invitation,
                        )
                    }
                }
            val holder = mailPid.get(10, TimeUnit.SECONDS)
            val prepare =
                executor.submit<FinalizedCompanyMergeCleanupResult?> {
                    TransactionTemplate(fixtureTransactions).execute {
                        preparePid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                        cleanup.prepare(claim, now)
                    }
                }
            val waiter = preparePid.get(10, TimeUnit.SECONDS)
            await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20)).untilAsserted {
                val state =
                    jdbc.queryForMap(
                        "SELECT ?=ANY(pg_blocking_pids(?)) AS blocked_by_mail,wait_event_type FROM pg_stat_activity WHERE pid=?",
                        holder,
                        waiter,
                        waiter,
                    )
                assertThat(state["blocked_by_mail"]).isEqualTo(true)
                assertThat(state["wait_event_type"]).isEqualTo("Lock")
            }
            release.countDown()
            mail.get(10, TimeUnit.SECONDS)
            assertThat(prepare.get(10, TimeUnit.SECONDS)).isEqualTo(FinalizedCompanyMergeCleanupResult.Prepared)
            assertThat(
                jdbc.queryForObject(
                    "SELECT documents_scheduled_at=? AND updated_at=? FROM company_merge_finalized_cleanup_jobs WHERE case_id=?",
                    Boolean::class.java,
                    now.plusMinutes(1),
                    now.plusMinutes(1),
                    f.caseId,
                ),
            ).isTrue()
            assertThat(latest(f.sourceCompanyId)).isEqualTo(now.plusMinutes(1))
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun latest(sourceId: Long): OffsetDateTime? =
        TransactionTemplate(fixtureTransactions).execute {
            jdbc.queryForObject("SELECT id FROM companies WHERE id=? FOR UPDATE", Long::class.java, sourceId)
            jdbc.queryForList(
                "SELECT invitation_id,delivery_version FROM company_membership_invitation_mail_deliveries " +
                    "WHERE invitation_id IN (SELECT id FROM company_membership_invitations WHERE company_id=?) " +
                    "ORDER BY invitation_id,delivery_version FOR UPDATE",
                sourceId,
            )
            reader.latestOccurredAt(sourceId)
        }

    private fun invitation(f: Fixture): Long =
        jdbc.queryForObject(
            "INSERT INTO company_membership_invitations(company_id,invited_email,invitee_display_name,invited_by_account_id,representative,proposed_position_name,status,version,delivery_version,expires_at,canceled_at,created_at,updated_at,completed_at) VALUES (?,'owned-time@example.com','대상',?,false,'사원','CANCELED',2,1,?,?,?,?,?) RETURNING id",
            Long::class.java,
            f.sourceCompanyId,
            f.sourceAccounts.first().first,
            now.plusYears(2),
            now.minusMinutes(1),
            now.minusDays(1),
            now.minusMinutes(1),
            now.minusMinutes(1),
        )!!

    private fun certificationWithProvenance(
        companyId: Long,
        observedAt: OffsetDateTime,
    ) {
        val snapshot = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename,content_sha256,status,total_row_count,success_row_count,failure_row_count,duplicate_row_count,company_count,uploaded_at,processing_started_at,processed_at,created_at,updated_at) VALUES (?,'G2B_REPORT',?,?,?,?,'PROCESSED',1,1,0,0,1,?,?,?,?,?)",
            snapshot,
            "owned-time-${UUID.randomUUID()}",
            now.toLocalDate(),
            "synthetic.tsv",
            "a".repeat(64),
            now,
            now,
            now,
            now,
            now,
        )
        val reportCompany =
            jdbc.queryForObject(
                "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) SELECT ?,business_number,? FROM companies WHERE id=? RETURNING id",
                Long::class.java,
                snapshot,
                now,
                companyId,
            )!!
        val observation =
            jdbc.queryForObject(
                "INSERT INTO procurement_company_certification_observations(report_company_id,source_row_number,certification_type,raw_value,normalized_status,created_at) VALUES (?,1,'DISABLED_OWNED','Y','YES',?) RETURNING id",
                Long::class.java,
                reportCompany,
                now,
            )!!
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source,source_snapshot_id,source_observation_id,source_snapshot_date,version,is_active,confirmed_at,created_at,updated_at) VALUES (?,?,'DISABLED_OWNED','YES','AUTO_INITIAL',?,?,?,1,true,?,?,?)",
            id,
            companyId,
            snapshot,
            observation,
            now.toLocalDate(),
            now,
            now,
            now,
        )
        val history =
            jdbc.queryForObject(
                "INSERT INTO company_public_certification_value_history(certification_value_id,company_id,certification_type,action,after_status,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,created_at) VALUES (?,?,'DISABLED_OWNED','ADD','YES',1,'AUTO_INITIAL',?,?,?,?) RETURNING id",
                Long::class.java,
                id,
                companyId,
                snapshot,
                observation,
                now,
                now,
            )!!
        jdbc.update(
            "INSERT INTO company_public_certification_provenances(certification_value_id,certification_history_id,source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
            id,
            history,
            snapshot,
            observation,
            observedAt,
            now,
        )
    }
}
