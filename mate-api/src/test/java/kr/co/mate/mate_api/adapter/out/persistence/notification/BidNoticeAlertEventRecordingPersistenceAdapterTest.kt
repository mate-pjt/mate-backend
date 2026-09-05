package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventCommitCommand
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventRecord
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeReannouncementRelation
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.OffsetDateTime

@Testcontainers
class BidNoticeAlertEventRecordingPersistenceAdapterTest {
    private lateinit var jdbc: JdbcTemplate
    private lateinit var adapter: BidNoticeAlertEventRecordingPersistenceAdapter

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(102)
        val postgres = server.container
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("103"))
            .load()
            .migrate()
        val dsl = DSL.using(dataSource, SQLDialect.POSTGRES)
        adapter = BidNoticeAlertEventRecordingPersistenceAdapter(dsl, BidNoticeAlertEventPersistenceWriter(dsl))
    }

    @Test
    fun `context query is bounded by applied keys and applied previous numbers`() {
        val appliedPrevious = insertNotice("LATE", "00", PUBLISHED.minusDays(2))
        val appliedTarget = insertNotice("CURRENT", "02", PUBLISHED, true, "EXACT")
        val matchingUnresolved = insertNotice("NEW", "00", PUBLISHED.plusDays(1), true, "LATE")
        val matchingSameNumberUnresolved = insertNotice("LATE", "02", PUBLISHED.plusDays(1), true)
        insertNotice("OTHER", "00", PUBLISHED.plusDays(1), true, "NOT-APPLIED")
        insertNotice("OTHER-SAME", "02", PUBLISHED.plusDays(1), true)
        insertNotice("EXACT", "01", PUBLISHED.minusDays(1))
        insertNotice("CURRENT", "01", PUBLISHED.minusHours(1))
        insertNotice("EXACT", "00", PUBLISHED.minusDays(3), deleted = true)

        val context =
            adapter.loadContext(
                setOf(BidNoticeSourceKey("LATE", "00"), BidNoticeSourceKey("CURRENT", "02")),
                setOf("LATE", "CURRENT"),
            )

        assertThat(context.targetNotices.map { it.id }).containsExactlyInAnyOrder(
            appliedPrevious,
            appliedTarget,
            matchingUnresolved,
            matchingSameNumberUnresolved,
        )
        assertThat(context.previousNoticeCandidates.map { it.key }).containsExactlyInAnyOrder(
            BidNoticeSourceKey("LATE", "00"),
            BidNoticeSourceKey("LATE", "02"),
            BidNoticeSourceKey("EXACT", "01"),
        )
    }

    @Test
    fun `same event replay preserves first detection and current dispatch state`() {
        val previousId = insertNotice("PREVIOUS", "00", PUBLISHED.minusDays(1))
        val targetId = insertNotice("TARGET", "00", PUBLISHED, true, "PREVIOUS")
        val first = commit(targetId, previousId, DETECTED, "재공고 본문")
        adapter.commit(first)
        val dispatchedAt = DETECTED.plusMinutes(10)
        jdbc.update("UPDATE bid_notice_alert_events SET dispatched_at=? WHERE deduplication_key=?", dispatchedAt, EVENT_KEY)

        adapter.commit(commit(targetId, previousId, DETECTED.plusMinutes(5), "재공고 본문"))

        val storedDetectedAt =
            jdbc.queryForObject(
                "SELECT detected_at FROM bid_notice_alert_events WHERE deduplication_key=?",
                OffsetDateTime::class.java,
                EVENT_KEY,
            )
        val storedDispatchedAt =
            jdbc.queryForObject(
                "SELECT dispatched_at FROM bid_notice_alert_events WHERE deduplication_key=?",
                OffsetDateTime::class.java,
                EVENT_KEY,
            )
        assertThat(storedDetectedAt).isEqualTo(DETECTED)
        assertThat(storedDispatchedAt).isEqualTo(dispatchedAt)
        assertThat(jdbc.queryForObject("SELECT previous_bid_notice_id FROM bid_notices WHERE id=?", Long::class.java, targetId))
            .isEqualTo(previousId)
    }

    @Test
    fun `같은 재공고 사건의 원문 발생 시각이나 표시 내용이 달라지면 실패한다`() {
        val previousId = insertNotice("PREVIOUS", "00", PUBLISHED.minusDays(1))
        val targetId = insertNotice("TARGET", "00", PUBLISHED, true, "PREVIOUS")
        adapter.commit(commit(targetId, previousId, DETECTED, "최초 본문"))

        val changedSourceOccurredAt =
            commit(targetId, previousId, DETECTED.plusMinutes(1), "최초 본문").let { recording ->
                recording.copy(
                    events = recording.events.map { event -> event.copy(sourceOccurredAt = PUBLISHED.plusMinutes(1)) },
                )
            }
        assertThatThrownBy { adapter.commit(changedSourceOccurredAt) }
            .isInstanceOf(IllegalStateException::class.java)

        assertThatThrownBy {
            adapter.commit(commit(targetId, previousId, DETECTED.plusMinutes(1), "다른 본문"))
        }.isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `existing different previous relation is rejected`() {
        val expectedPreviousId = insertNotice("EXPECTED", "00", PUBLISHED.minusDays(2))
        val otherPreviousId = insertNotice("OTHER", "00", PUBLISHED.minusDays(1))
        val targetId = insertNotice("TARGET", "00", PUBLISHED, true, "EXPECTED")
        jdbc.update("UPDATE bid_notices SET previous_bid_notice_id=? WHERE id=?", otherPreviousId, targetId)

        assertThatThrownBy {
            adapter.commit(
                BidNoticeAlertEventCommitCommand(
                    reannouncementRelations = listOf(BidNoticeReannouncementRelation(targetId, expectedPreviousId)),
                    events = emptyList(),
                ),
            )
        }.isInstanceOf(IllegalStateException::class.java)
    }

    private fun commit(
        targetId: Long,
        previousId: Long,
        detectedAt: OffsetDateTime,
        body: String,
    ) = BidNoticeAlertEventCommitCommand(
        reannouncementRelations = listOf(BidNoticeReannouncementRelation(targetId, previousId)),
        events =
            listOf(
                BidNoticeAlertEventRecord(
                    eventType = BidNoticeAlertEventType.REANNOUNCED,
                    followedBidNoticeId = previousId,
                    targetBidNoticeId = targetId,
                    deduplicationKey = EVENT_KEY,
                    sourceOccurredAt = PUBLISHED,
                    detectedAt = detectedAt,
                    titleSnapshot = "재공고",
                    bodySnapshot = body,
                    actionPathSnapshot = "/bid-notices/$targetId",
                ),
            ),
    )

    private fun insertNotice(
        number: String,
        order: String,
        publishedAt: OffsetDateTime,
        reannouncement: Boolean = false,
        previousNo: String? = null,
        deleted: Boolean = false,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO bid_notices(
                    bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,notice_published_at,
                    is_reannouncement,previous_bid_notice_no,deleted_at
                ) VALUES (?,?,?,?,?,?,?,?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                number,
                order,
                "공고 $number-$order",
                "CONSTRUCTION",
                "NORMAL",
                publishedAt,
                reannouncement,
                previousNo,
                PUBLISHED.takeIf { deleted },
            ),
        )

    private companion object {
        const val EVENT_KEY = "bid-notice:reannounced:previous:target"
        val PUBLISHED: OffsetDateTime = OffsetDateTime.parse("2026-09-04T08:00:00+09:00")
        val DETECTED: OffsetDateTime = OffsetDateTime.parse("2026-09-04T09:00:00+09:00")
    }
}
