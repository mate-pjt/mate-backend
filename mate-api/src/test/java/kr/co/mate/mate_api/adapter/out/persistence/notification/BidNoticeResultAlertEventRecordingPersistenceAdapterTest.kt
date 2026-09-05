package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventRecord
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventType
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeAlertEventDispatchService
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeResultAlertEventRecordingService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.OffsetDateTime

@Testcontainers
class BidNoticeResultAlertEventRecordingPersistenceAdapterTest {
    private lateinit var jdbc: JdbcTemplate
    private lateinit var adapter: BidNoticeResultAlertEventRecordingPersistenceAdapter
    private lateinit var service: BidNoticeResultAlertEventRecordingService
    private lateinit var dispatchService: BidNoticeAlertEventDispatchService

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
        val writer = BidNoticeAlertEventPersistenceWriter(dsl)
        adapter = BidNoticeResultAlertEventRecordingPersistenceAdapter(dsl, writer)
        dispatchService = mock(BidNoticeAlertEventDispatchService::class.java)
        service = BidNoticeResultAlertEventRecordingService(adapter, dispatchService)
    }

    @Test
    fun `결과별 사건은 처리 시각과 고정 표시값을 결과가 속한 공고에 기록한다`() {
        val noticeId = insertNotice("RESULT-EVENT", "결과 공고")
        val firstResultId = insertResult(noticeId, "1", "001")
        val secondResultId = insertResult(noticeId, "2", "001")
        val rebidResultId = insertResult(noticeId, "1", "002")

        service.recordCompletedResults(setOf(secondResultId, rebidResultId, firstResultId), RECORDED_AT)

        val rows =
            jdbc.queryForList(
                """
                SELECT event_type, followed_bid_notice_id, target_bid_notice_id, bid_notice_result_id,
                       deduplication_key, source_occurred_at, detected_at, title_snapshot,
                       body_snapshot, action_path_snapshot
                FROM bid_notice_alert_events
                ORDER BY bid_notice_result_id
                """.trimIndent(),
            )
        assertThat(rows.map { it["bid_notice_result_id"] as Long })
            .containsExactlyInAnyOrder(firstResultId, secondResultId, rebidResultId)
        rows.forEach { row ->
            val resultId = row["bid_notice_result_id"] as Long
            assertThat(row["event_type"]).isEqualTo("RESULT_COMPLETED")
            assertThat(row["followed_bid_notice_id"]).isEqualTo(noticeId)
            assertThat(row["target_bid_notice_id"]).isEqualTo(noticeId)
            assertThat(row["deduplication_key"]).isEqualTo("bid-notice:result-completed:$resultId")
            assertThat((row["source_occurred_at"] as java.sql.Timestamp).toInstant()).isEqualTo(RECORDED_AT.toInstant())
            assertThat((row["detected_at"] as java.sql.Timestamp).toInstant()).isEqualTo(RECORDED_AT.toInstant())
            assertThat(row["title_snapshot"]).isEqualTo("개찰 결과가 공개되었습니다")
            assertThat(row["body_snapshot"]).isEqualTo("결과 공고")
            assertThat(row["action_path_snapshot"]).isEqualTo("/bid-notices/$noticeId")
        }
        verify(dispatchService).dispatchPublishedNotices(setOf(noticeId))
    }

    @Test
    fun `같은 결과를 더 늦게 다시 기록해도 최초 처리 시각을 보존한다`() {
        val noticeId = insertNotice("RESULT-REPLAY", "재처리 공고")
        val resultId = insertResult(noticeId, "1", "001")
        service.recordCompletedResults(setOf(resultId), RECORDED_AT)

        service.recordCompletedResults(setOf(resultId), RECORDED_AT.plusHours(2))

        val row =
            jdbc.queryForMap(
                """
                SELECT source_occurred_at, detected_at, dispatched_at
                FROM bid_notice_alert_events
                WHERE bid_notice_result_id = ?
                """.trimIndent(),
                resultId,
            )
        assertThat((row["source_occurred_at"] as java.sql.Timestamp).toInstant()).isEqualTo(RECORDED_AT.toInstant())
        assertThat((row["detected_at"] as java.sql.Timestamp).toInstant()).isEqualTo(RECORDED_AT.toInstant())
        assertThat(row["dispatched_at"]).isNull()
    }

    @Test
    fun `같은 결과 사건의 불변 내용이 달라지면 실패하고 결과와 다른 공고를 연결할 수 없다`() {
        val noticeId = insertNotice("RESULT-CONFLICT", "최초 공고명")
        val otherNoticeId = insertNotice("RESULT-OTHER", "다른 공고")
        val resultId = insertResult(noticeId, "1", "001")
        service.recordCompletedResults(setOf(resultId), RECORDED_AT)

        val changed = event(resultId, noticeId, body = "바뀐 공고명")
        assertThatThrownBy { adapter.recordEvents(listOf(changed)) }
            .isInstanceOf(IllegalStateException::class.java)

        val changedRelation = event(resultId, otherNoticeId, body = "최초 공고명")
        assertThatThrownBy { adapter.recordEvents(listOf(changedRelation)) }
            .isInstanceOf(IllegalStateException::class.java)

        val mismatched =
            event(resultId, otherNoticeId, body = "다른 공고")
                .copy(deduplicationKey = "bid-notice:result-completed:mismatched:$resultId")
        assertThatThrownBy { adapter.recordEvents(listOf(mismatched)) }
            .hasRootCauseInstanceOf(org.postgresql.util.PSQLException::class.java)
    }

    private fun event(
        resultId: Long,
        noticeId: Long,
        body: String,
    ) = BidNoticeAlertEventRecord(
        eventType = BidNoticeAlertEventType.RESULT_COMPLETED,
        followedBidNoticeId = noticeId,
        targetBidNoticeId = noticeId,
        bidNoticeResultId = resultId,
        deduplicationKey = "bid-notice:result-completed:$resultId",
        sourceOccurredAt = RECORDED_AT,
        detectedAt = RECORDED_AT,
        titleSnapshot = "개찰 결과가 공개되었습니다",
        bodySnapshot = body,
        actionPathSnapshot = "/bid-notices/$noticeId",
    )

    private fun insertNotice(
        number: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status)
                VALUES (?, '000', ?, 'CONSTRUCTION', 'NORMAL') RETURNING id
                """.trimIndent(),
                Long::class.java,
                number,
                name,
            ),
        )

    private fun insertResult(
        noticeId: Long,
        classification: String,
        rebidNo: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO bid_notice_results(bid_notice_id,bid_clsfc_no,rbid_no,result_status)
                VALUES (?, ?, ?, 'OPENED') RETURNING id
                """.trimIndent(),
                Long::class.java,
                noticeId,
                classification,
                rebidNo,
            ),
        )

    private companion object {
        val RECORDED_AT: OffsetDateTime = OffsetDateTime.parse("2026-09-04T13:00:00+09:00")
    }
}
