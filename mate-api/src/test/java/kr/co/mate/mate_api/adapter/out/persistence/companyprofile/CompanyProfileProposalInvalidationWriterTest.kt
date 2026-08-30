package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyProfileProposalInvalidationWriterTest {
    @Autowired
    private lateinit var writer: CompanyProfileProposalInvalidationWriter

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @AfterEach
    fun cleanFixtures() {
        jdbc.update(
            "DELETE FROM company_profile_change_proposal_items WHERE company_id IN " +
                "(SELECT id FROM companies WHERE company_name='proposal-invalidation')",
        )
        jdbc.update(
            "DELETE FROM company_profile_change_proposals WHERE company_id IN " +
                "(SELECT id FROM companies WHERE company_name='proposal-invalidation')",
        )
        jdbc.update("DELETE FROM procurement_company_report_snapshots WHERE report_name LIKE 'proposal-invalidation-%'")
        jdbc.update("DELETE FROM companies WHERE company_name='proposal-invalidation'")
        jdbc.update("DELETE FROM accounts WHERE email LIKE 'proposal-invalidation-%'")
    }

    @Test
    fun `미결 항목만 무효화하고 완료 항목을 보존하며 묶음 상태를 다시 계산한다`() {
        val companyId = insertCompany()
        val accountId = insertAccount()
        val allInvalidated = insertProposal(companyId)
        val mixed = insertProposal(companyId)
        val pendingFirst = insertProposal(companyId)
        val pendingIds =
            listOf(
                insertItem(allInvalidated, companyId, highUuid()),
                insertItem(allInvalidated, companyId, lowUuid()),
                insertItem(mixed, companyId, UUID.randomUUID()),
                insertItem(pendingFirst, companyId, UUID.randomUUID()),
            )
        val supersededId = insertItem(mixed, companyId, UUID.randomUUID(), "SUPERSEDED")
        val acceptedId = insertItem(pendingFirst, companyId, UUID.randomUUID(), "ACCEPTED", accountId)
        val rejectedId = insertItem(pendingFirst, companyId, UUID.randomUUID(), "REJECTED", accountId)
        val invalidatedAt = OffsetDateTime.now(ZoneOffset.UTC)

        val result = invalidate(companyId, invalidatedAt)

        assertThat(result).isEqualTo(CompanyProfileProposalInvalidationWriteResult(4, 3))
        assertThat(proposalStatus(allInvalidated)).isEqualTo("INVALIDATED")
        assertThat(proposalStatus(mixed)).isEqualTo("DECIDED")
        assertThat(proposalStatus(pendingFirst)).isEqualTo("DECIDED")
        assertThat(itemRows(pendingIds)).allSatisfy { row ->
            assertThat(row)
                .containsEntry("status", "INVALIDATED")
                .containsEntry("invalidation_reason", "BUSINESS_NUMBER_CORRECTED")
                .containsEntry("version", 2L)
        }
        assertThat(pendingIds).allSatisfy { itemId -> assertThat(itemInvalidatedAtMatches(itemId, invalidatedAt)).isTrue() }
        assertThat(itemRow(supersededId))
            .containsEntry("status", "SUPERSEDED")
            .containsEntry("version", 1L)
            .containsEntry("invalidation_reason", null)
        assertThat(itemRow(acceptedId))
            .containsEntry("status", "ACCEPTED")
            .containsEntry("version", 1L)
            .containsEntry("invalidation_reason", null)
        assertThat(itemRow(rejectedId))
            .containsEntry("status", "REJECTED")
            .containsEntry("version", 1L)
            .containsEntry("invalidation_reason", null)

        val proposalVersions = proposalVersions(listOf(allInvalidated, mixed, pendingFirst))
        assertThat(invalidate(companyId, invalidatedAt.plusSeconds(1)))
            .isEqualTo(CompanyProfileProposalInvalidationWriteResult(0, 0))
        assertThat(proposalVersions(listOf(allInvalidated, mixed, pendingFirst))).isEqualTo(proposalVersions)
    }

    @Test
    fun `역순으로 만들어진 항목과 제안도 같은 순서로 잠가 동시 재호출을 한 번만 반영한다`() {
        val companyId = insertCompany()
        val proposalHigh = insertProposal(companyId, highUuid())
        val proposalLow = insertProposal(companyId, lowUuid())
        insertItem(proposalHigh, companyId, highUuid())
        insertItem(proposalLow, companyId, lowUuid())
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        val results =
            try {
                val tasks =
                    List(2) {
                        executor.submit(
                            Callable {
                                ready.countDown()
                                start.await()
                                invalidate(companyId, OffsetDateTime.now(ZoneOffset.UTC))
                            },
                        )
                    }
                ready.await()
                start.countDown()
                tasks.map { it.get() }
            } finally {
                executor.shutdownNow()
            }

        assertThat(results).containsExactlyInAnyOrder(
            CompanyProfileProposalInvalidationWriteResult(2, 2),
            CompanyProfileProposalInvalidationWriteResult(0, 0),
        )
        assertThat(proposalStatus(proposalHigh)).isEqualTo("INVALIDATED")
        assertThat(proposalStatus(proposalLow)).isEqualTo("INVALIDATED")
        assertThat(proposalVersions(listOf(proposalHigh, proposalLow)).values).containsOnly(2L)
    }

    private fun invalidate(
        companyId: Long,
        invalidatedAt: OffsetDateTime,
    ): CompanyProfileProposalInvalidationWriteResult =
        requireNotNull(transactionTemplate.execute { writer.invalidatePending(dsl, companyId, invalidatedAt) })

    private fun insertProposal(
        companyId: Long,
        proposalId: UUID = UUID.randomUUID(),
    ): UUID {
        val snapshotId = insertSnapshot()
        jdbc.update(
            "INSERT INTO company_profile_change_proposals(id,company_id,source_type,source_snapshot_id,status,version," +
                "detected_at,created_at,updated_at) VALUES (?,?,'G2B_REPORT',?,'PENDING',1,?,?,?)",
            proposalId,
            companyId,
            snapshotId,
            NOW,
            NOW,
            NOW,
        )
        return proposalId
    }

    private fun insertItem(
        proposalId: UUID,
        companyId: Long,
        itemId: UUID,
        status: String = "PENDING",
        accountId: Long? = null,
    ): UUID {
        val supersedingSnapshotId = if (status == "SUPERSEDED") insertSnapshot() else null
        val decidedAt = if (status == "ACCEPTED" || status == "REJECTED") NOW else null
        jdbc.update(
            "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                "display_industry_id,normalized_source_name,after_amount_krw,expected_target_version,status,version," +
                "superseded_by_snapshot_id,decided_by_account_id,decided_at,created_at,updated_at) " +
                "VALUES (?,?,?,'CAPABILITY_AMOUNT','ADD',?,?,'테스트 업종',100,0,?,1,?,?,?,?,?)",
            itemId,
            proposalId,
            companyId,
            digest(),
            industryId(),
            status,
            supersedingSnapshotId,
            accountId,
            decidedAt,
            NOW,
            NOW,
        )
        return itemId
    }

    private fun insertSnapshot(): UUID =
        UUID.randomUUID().also { snapshotId ->
            jdbc.update(
                "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename," +
                    "content_sha256,status,total_row_count,success_row_count,company_count,uploaded_at,processing_started_at," +
                    "processed_at,created_at,updated_at) " +
                    "VALUES (?,'G2B_REPORT',?,?,'proposal.tsv',?,'PROCESSED',1,1,1,?,?,?,?,?)",
                snapshotId,
                "proposal-invalidation-${UUID.randomUUID()}",
                LocalDate.of(2026, 8, 30),
                digest(),
                NOW,
                NOW,
                NOW,
                NOW,
                NOW,
            )
        }

    private fun insertCompany(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                    "VALUES ('CONSTRUCTION','proposal-invalidation',?,'대표','LEGACY') RETURNING id",
                Long::class.java,
                randomBusinessNumber(),
            ),
        )

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "proposal-invalidation-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun industryId(): Long = requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))

    private fun proposalStatus(proposalId: UUID): String =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT status FROM company_profile_change_proposals WHERE id=?",
                String::class.java,
                proposalId,
            ),
        )

    private fun proposalVersions(proposalIds: List<UUID>): Map<UUID, Long> =
        jdbc
            .queryForList(
                "SELECT id,version FROM company_profile_change_proposals WHERE id IN (${proposalIds.joinToString { "?" }})",
                *proposalIds.toTypedArray(),
            ).associate { UUID.fromString(it["id"].toString()) to requireNotNull(it["version"] as? Number).toLong() }

    private fun itemRows(itemIds: List<UUID>): List<Map<String, Any?>> = itemIds.map(::itemRow)

    private fun itemRow(itemId: UUID): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT status,version,invalidation_reason FROM company_profile_change_proposal_items WHERE id=?",
            itemId,
        )

    private fun itemInvalidatedAtMatches(
        itemId: UUID,
        invalidatedAt: OffsetDateTime,
    ): Boolean =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT invalidated_at=? FROM company_profile_change_proposal_items WHERE id=?",
                Boolean::class.java,
                invalidatedAt,
                itemId,
            ),
        )

    private fun digest(): String =
        UUID
            .randomUUID()
            .toString()
            .replace("-", "")
            .repeat(2)

    private fun lowUuid(): UUID = UUID.fromString("00000000-0000-0000-0000-${randomHex(12)}")

    private fun highUuid(): UUID = UUID.fromString("ffffffff-ffff-ffff-ffff-${randomHex(12)}")

    private fun randomHex(length: Int): String =
        UUID
            .randomUUID()
            .toString()
            .replace("-", "")
            .take(length)

    private fun randomBusinessNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '4')
            .take(10)

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1)
    }
}
