package kr.co.mate.mate_api.adapter.out.persistence.adminaudit

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventPageQuery
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventQueryPort
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class AdminAuditEventQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var queryPort: AdminAuditEventQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    @DisplayName("감사 조회는 target 공고만 안정 정렬된 bounded page로 반환한다")
    fun findPage_targetAndOrdering_returnsOnlyOwnedPage() {
        val noticeId = insertNotice("AUDIT-QUERY-OWNER", deleted = false)
        val otherNoticeId = insertNotice("AUDIT-QUERY-OTHER", deleted = false)
        insertEvent(noticeId, "2026-08-14T09:00:00+09:00", "first")
        insertEvent(noticeId, "2026-08-14T09:01:00+09:00", "second")
        insertEvent(otherNoticeId, "2026-08-14T09:02:00+09:00", "other")

        val page = queryPort.findPage(AdminAuditEventPageQuery(noticeId, page = 0, size = 1))

        assertThat(page.totalElements).isEqualTo(2)
        assertThat(page.items).hasSize(1)
        assertThat(page.items.single().safeSummary).isEqualTo("second")
        assertThat(queryPort.existsActiveBidNotice(noticeId)).isTrue()
        assertThat(queryPort.existsActiveBidNotice(Long.MAX_VALUE)).isFalse()
    }

    @Test
    @DisplayName("감사 조회는 soft-deleted 공고를 활성 공고로 인정하지 않는다")
    fun existsActiveBidNotice_deletedNotice_returnsFalse() {
        val deletedId = insertNotice("AUDIT-QUERY-DELETED", deleted = true)

        assertThat(queryPort.existsActiveBidNotice(deletedId)).isFalse()
    }

    private fun insertNotice(
        noticeNo: String,
        deleted: Boolean,
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, deleted_at) VALUES (?, '000', ?, 'GOODS', 'NORMAL', CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE NULL END) RETURNING id",
            Long::class.java,
            noticeNo,
            noticeNo,
            deleted,
        ) ?: error("notice id missing")

    private fun insertEvent(
        noticeId: Long,
        occurredAt: String,
        summary: String,
    ) {
        val now = OffsetDateTime.parse(occurredAt)
        jdbcTemplate.update(
            """
            INSERT INTO admin_audit_events (
                action, command_id, target_type, target_id, actor_principal, result,
                safe_summary, occurred_at, created_at
            ) VALUES ('RECOLLECT_PURCHASE_ITEMS', ?, 'BID_NOTICE', ?, 'internal-api', 'ACCEPTED', ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            noticeId,
            summary,
            now,
            now,
        )
    }
}
