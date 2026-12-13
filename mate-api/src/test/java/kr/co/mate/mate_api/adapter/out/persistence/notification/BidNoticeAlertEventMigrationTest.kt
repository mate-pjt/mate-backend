package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.OffsetDateTime

/** V103의 재공고 이력과 최신 취소 사건의 참조·알림 종류 제약을 검증한다. */
@Testcontainers
class BidNoticeAlertEventMigrationTest {
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(102)
        val postgres = server.container
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        migrateTo(MigrationVersion.fromVersion("103"))
    }

    @Test
    fun `V103 keeps compatible defaults and allows all bid notice notification types`() {
        val accountId = insertAccount()
        val noticeId = insertBidNotice("CURRENT")

        val history = jdbc.queryForMap("SELECT * FROM bid_notices WHERE id=?", noticeId)
        assertThat(history["is_reannouncement"]).isEqualTo(false)
        assertThat(history["previous_bid_notice_no"]).isNull()
        listOf(
            "BID_NOTICE_CORRECTED",
            "BID_NOTICE_REANNOUNCED",
            "BID_NOTICE_RESULT_COMPLETED",
        ).forEachIndexed { index, type ->
            assertThat(
                jdbc.update(
                    "INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,created_at) VALUES (?,?,?,?,?)",
                    accountId,
                    type,
                    noticeId,
                    "bid-notice-event:$index",
                    NOW.plusSeconds(index.toLong()),
                ),
            ).isEqualTo(1)
        }
    }

    @Test
    fun `V103 allows previous notice fields only for reannouncement history and rejects self reference`() {
        val previousId = insertBidNotice("PREVIOUS")
        val reannouncementId = insertBidNotice("REANNOUNCEMENT")
        val falseWithNumberId = insertBidNotice("FALSE-WITH-NUMBER")
        val falseWithIdId = insertBidNotice("FALSE-WITH-ID")

        assertThat(
            jdbc.update(
                "UPDATE bid_notices SET is_reannouncement=TRUE,previous_bid_notice_no='PREVIOUS',previous_bid_notice_id=? WHERE id=?",
                previousId,
                reannouncementId,
            ),
        ).isEqualTo(1)
        assertThatThrownBy {
            jdbc.update("UPDATE bid_notices SET previous_bid_notice_no='PREVIOUS' WHERE id=?", falseWithNumberId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update("UPDATE bid_notices SET previous_bid_notice_id=? WHERE id=?", previousId, falseWithIdId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE bid_notices SET is_reannouncement=TRUE,previous_bid_notice_no='REANNOUNCEMENT',previous_bid_notice_id=? WHERE id=?",
                reannouncementId,
                reannouncementId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `V103 accepts the three event reference shapes and rejects mismatched shapes`() {
        val followedId = insertBidNotice("FOLLOWED")
        val targetId = insertBidNotice("TARGET")
        val resultId = insertBidResult(targetId)

        assertThat(insertEvent("CORRECTED", targetId, targetId, null, "corrected:$targetId")).isEqualTo(1)
        assertThat(insertEvent("REANNOUNCED", followedId, targetId, null, "reannounced:$followedId:$targetId")).isEqualTo(1)
        assertThat(insertEvent("RESULT_COMPLETED", targetId, targetId, resultId, "result:$resultId")).isEqualTo(1)

        assertThatThrownBy {
            insertEvent("CORRECTED", followedId, targetId, null, "invalid-corrected")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            insertEvent("REANNOUNCED", targetId, targetId, null, "invalid-reannounced")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            insertEvent("RESULT_COMPLETED", targetId, targetId, null, "invalid-result")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            insertEvent("CORRECTED", targetId, targetId, null, "corrected:$targetId")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `최신 취소 사건은 해당 공고만 참조하고 개찰 결과는 참조하지 않는다`() {
        migrateTo(MigrationVersion.LATEST)
        val validated =
            jdbc.queryForList(
                """
                SELECT conname FROM pg_constraint
                WHERE conrelid = 'bid_notice_alert_events'::regclass AND contype = 'c' AND convalidated
                """.trimIndent(),
                String::class.java,
            )
        assertThat(validated).contains("chk_bn_alert_event_type", "chk_bn_alert_event_references")

        val noticeId = insertBidNotice("CANCELLED")
        val otherId = insertBidNotice("OTHER")
        val resultId = insertBidResult(noticeId)
        assertThat(insertEvent("CANCELLED", noticeId, noticeId, null, "cancelled")).isEqualTo(1)
        assertThatThrownBy {
            insertEvent("CANCELLED", noticeId, otherId, null, "cancelled-other")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
            .hasMessageContaining("chk_bn_alert_event_references")
        assertThatThrownBy {
            insertEvent("CANCELLED", noticeId, noticeId, resultId, "cancelled-result")
        }.isInstanceOf(DataIntegrityViolationException::class.java)
            .hasMessageContaining("chk_bn_alert_event_references")
    }

    @Test
    fun `V103 does not create events for existing corrected notices or opened results`() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(102)
        val noticeId = insertBidNotice("PREEXISTING")
        jdbc.update(
            "UPDATE bid_notices SET status='MODIFIED',notice_changed_at=? WHERE id=?",
            NOW.minusDays(1),
            noticeId,
        )
        insertBidResult(noticeId)

        migrateTo(MigrationVersion.fromVersion("103"))

        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_notice_alert_events", Int::class.java)).isZero()
        assertThat(
            jdbc.queryForMap(
                "SELECT is_reannouncement,previous_bid_notice_no,previous_bid_notice_id FROM bid_notices WHERE id=?",
                noticeId,
            ),
        ).containsEntry("is_reannouncement", false)
            .containsEntry("previous_bid_notice_no", null)
            .containsEntry("previous_bid_notice_id", null)
    }

    @Test
    fun `V103 rejects unsafe action paths and reversed event times`() {
        val noticeId = insertBidNotice("SAFE-PATH")
        listOf(
            "//bid-notices/$noticeId",
            "https://evil.example/bid-notices/$noticeId",
            "/bid-notices/%2f$noticeId",
            "/bid notices/$noticeId",
        ).forEachIndexed { index, path ->
            assertThatThrownBy {
                insertEvent(
                    "CORRECTED",
                    noticeId,
                    noticeId,
                    null,
                    "unsafe-path:$index",
                    actionPath = path,
                )
            }.isInstanceOf(DataIntegrityViolationException::class.java)
        }
        assertThatThrownBy {
            insertEvent(
                "CORRECTED",
                noticeId,
                noticeId,
                null,
                "future-source",
                sourceOccurredAt = NOW.plusSeconds(1),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            insertEvent(
                "CORRECTED",
                noticeId,
                noticeId,
                null,
                "early-dispatch",
                dispatchedAt = NOW.minusSeconds(1),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertEvent(
        eventType: String,
        followedId: Long,
        targetId: Long,
        resultId: Long?,
        deduplicationKey: String,
        sourceOccurredAt: OffsetDateTime = NOW.minusMinutes(1),
        detectedAt: OffsetDateTime = NOW,
        dispatchedAt: OffsetDateTime? = null,
        actionPath: String = "/bid-notices/$targetId",
    ): Int =
        jdbc.update(
            """
            INSERT INTO bid_notice_alert_events(
                event_type,followed_bid_notice_id,target_bid_notice_id,bid_notice_result_id,deduplication_key,
                source_occurred_at,detected_at,title_snapshot,body_snapshot,action_path_snapshot,dispatched_at
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?)
            """.trimIndent(),
            eventType,
            followedId,
            targetId,
            resultId,
            deduplicationKey,
            sourceOccurredAt,
            detectedAt,
            "공고 알림",
            "공고에 새로운 사건이 발생했습니다.",
            actionPath,
            dispatchedAt,
        )

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES ('mat174@example.com','ACTIVE') RETURNING id",
                Long::class.java,
            ),
        )

    private fun insertBidNotice(number: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES (?,'00','알림 공고','CONSTRUCTION','NORMAL') RETURNING id",
                Long::class.java,
                number,
            ),
        )

    private fun insertBidResult(bidNoticeId: Long): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO bid_notice_results(bid_notice_id,bid_clsfc_no,rbid_no,result_status) VALUES (?,'1','001','OPENED') RETURNING id",
                Long::class.java,
                bidNoticeId,
            ),
        )

    private fun migrateTo(version: MigrationVersion) {
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(version)
            .load()
            .migrate()
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-09-04T10:00:00+09:00")
    }
}
