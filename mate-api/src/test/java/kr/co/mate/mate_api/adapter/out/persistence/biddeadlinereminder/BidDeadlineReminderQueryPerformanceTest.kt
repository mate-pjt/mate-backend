package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderCandidate
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderTransactions
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.nio.file.Files
import java.nio.file.Path
import java.time.OffsetDateTime

@Tag("performance")
@SpringBootTest(properties = ["mate.bid-deadline-reminder.scheduler-enabled=false"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidDeadlineReminderQueryPerformanceTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var transactions: BidDeadlineReminderTransactions
    private val now = OffsetDateTime.parse("2026-09-05T12:00:00Z")

    @Test
    fun productionQueries_yearsOfHistoryAndDeliveredFollows_explainActualBindings() = measure(false)

    @Test
    fun productionQueries_retainedHistoricalFollows_fiftyCandidateReadsWithinRunBudget() = measure(true)

    private fun measure(retainedHistory: Boolean) {
        val free = Files.getFileStore(Path.of(".")).usableSpace
        assertThat(free).describedAs("fixture requires at least 8GiB free on the test host").isGreaterThan(8L * 1024 * 1024 * 1024)
        println("MAT176_SCALE hostFreeBytes=$free")
        val setupStarted = System.nanoTime()
        jdbc.execute("TRUNCATE accounts, bid_notices, bid_deadline_reminder_rules RESTART IDENTITY CASCADE")
        jdbc.update(
            """
            INSERT INTO bid_notices(id,bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,bid_end_date,deadline_reminder_eligible_from)
            SELECT n,'PERF-'||n,'00','역사 공고 '||n,'CONSTRUCTION','NORMAL',
                ?::timestamptz - (1 + n % 740) * interval '1 day', ?::timestamptz - interval '3 years'
            FROM generate_series(1,1100000) n
            """.trimIndent(),
            now,
            now,
        )
        jdbc.update(
            """
            INSERT INTO bid_notices(id,bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,bid_end_date,deadline_reminder_eligible_from)
            SELECT n,'PERF-'||n,'00','현재 공고 '||n,'CONSTRUCTION','NORMAL',
                ?::timestamptz + (1 + n % 10) * interval '1 minute', ?::timestamptz - interval '2 days'
            FROM generate_series(1100001,1110000) n
            """.trimIndent(),
            now,
            now,
        )
        jdbc.update(
            "INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) SELECT id,?::timestamptz-interval '3 years' FROM bid_notices",
            now,
        )
        jdbc.execute("INSERT INTO accounts(id,email,status) SELECT n,'perf-'||n||'@example.com','ACTIVE' FROM generate_series(1,10000) n")
        jdbc.update(
            """
            INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,created_at,updated_at)
            SELECT a,1100001 + ((a-1)*10+k)%10000,?::timestamptz-interval '2 days',?::timestamptz-interval '2 days',?::timestamptz-interval '2 days'
            FROM generate_series(1,10000) a CROSS JOIN generate_series(0,9) k
            """.trimIndent(),
            now,
            now,
            now,
        )
        if (retainedHistory) {
            jdbc.update(
                """
                INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,created_at,updated_at)
                SELECT a,1+(a-1)*20+k,?::timestamptz-interval '3 years',?::timestamptz-interval '3 years',?::timestamptz-interval '3 years'
                FROM generate_series(1,10000) a CROSS JOIN generate_series(0,19) k
                """.trimIndent(),
                now,
                now,
                now,
            )
        }
        jdbc.update(
            """
            INSERT INTO bid_deadline_reminder_rules(interval_value,interval_unit,offset_minutes,effective_from,created_at,updated_at,created_by_principal,updated_by_principal)
            SELECT m,'MINUTE',m,?::timestamptz-interval '2 days',?::timestamptz-interval '2 days',?::timestamptz-interval '2 days','scale','scale'
            FROM (VALUES (30),(60)) v(m)
            """.trimIndent(),
            now,
            now,
            now,
        )
        analyze()
        println("MAT176_SCALE setupMillis=${(System.nanoTime() - setupStarted) / 1_000_000} counts=${counts()}")

        var captured: CapturedQuery? = null
        val listener =
            object : ExecuteListener {
                override fun executeStart(ctx: ExecuteContext) {
                    val query = ctx.query() ?: return
                    if (query.sql.contains("FROM bid_deadline_reminder_rules r") ||
                        query.sql.contains("SELECT a.account_id, a.registered_at")
                    ) {
                        captured = CapturedQuery(query.sql, query.bindValues.toTypedArray())
                    }
                }
            }
        val observed = DSL.using(dsl.configuration().deriveAppending(DefaultExecuteListenerProvider(listener)))
        val adapter = BidDeadlineReminderCandidatePersistenceAdapter(BidDeadlineReminderSqlExecutor(observed))

        fun candidate(
            label: String,
            expected: Boolean,
        ) {
            val start = System.nanoTime()
            val result = transactions.execute(true, 10000) { budget -> listOfNotNull(adapter.findNext(now, null, budget)) }
            println("MAT176_SCALE phase=$label productionMillis=${(System.nanoTime() - start) / 1_000_000} resultCount=${result.size}")
            assertThat(result.isNotEmpty()).isEqualTo(expected)
            val query = requireNotNull(captured)
            assertThat(query.bindings.toList()).containsExactly(now, now, null, null, null, null)
            assertThat(query.sql).contains("CROSS JOIN LATERAL", "NOT EXISTS", "n.bid_end_date >", "LIMIT 1")
            explain(label, query)
        }
        candidate("undelivered", true)
        if (retainedHistory) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM account_bid_notice_alerts", Int::class.java)).isEqualTo(300000)
            val runStarted = System.nanoTime()
            var after: BidDeadlineReminderCandidate? = null
            val visited = mutableListOf<BidDeadlineReminderCandidate>()
            repeat(50) { index ->
                val elapsed = (System.nanoTime() - runStarted) / 1_000_000
                val remaining = 20000 - elapsed
                check(remaining > 0) { "MAT176 candidate run budget exhausted: completed=${visited.size} elapsedMillis=$elapsed" }
                val queryStarted = System.nanoTime()
                val next = transactions.execute(true, remaining) { budget -> listOfNotNull(adapter.findNext(now, after, budget)) }.single()
                println(
                    "MAT176_CURSOR index=$index queryMillis=${(System.nanoTime() - queryStarted) / 1_000_000} elapsedMillis=${(System.nanoTime() - runStarted) / 1_000_000} notice=${next.noticeId} rule=${next.ruleId}",
                )
                visited += next
                after = next
            }
            val elapsed = (System.nanoTime() - runStarted) / 1_000_000
            println("MAT176_CURSOR complete=${visited.size} totalMillis=$elapsed")
            assertThat(visited.distinct()).hasSize(50)
            assertThat(elapsed).describedAs("configured run budget, not a single-query latency SLA").isLessThanOrEqualTo(20000)
            explain("retained-history-last-cursor", requireNotNull(captured))
            println(
                "MAT176_SCALE retainedHistorySizes=${jdbc.queryForList(
                    "SELECT relname,pg_total_relation_size(oid) bytes FROM pg_class WHERE relname IN ('bid_notices','account_bid_notice_alerts') ORDER BY relname",
                )}",
            )
        }
        val first = transactions.execute(true, 10000) { budget -> listOfNotNull(adapter.findNext(now, null, budget)) }.single()
        val page = transactions.execute(true, 10000) { budget -> adapter.findRecipients(first, now, null, 200, budget) }
        assertThat(page).hasSize(10)
        explain("recipients-first", requireNotNull(captured))
        val tail = transactions.execute(true, 10000) { budget -> adapter.findRecipients(first, now, page[4], 200, budget) }
        assertThat(tail).containsExactlyElementsOf(page.drop(5))
        explain("recipients-keyset", requireNotNull(captured))

        val ledgerStarted = System.nanoTime()
        jdbc.update(
            """
            INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,title_snapshot,body_snapshot,action_path_snapshot,created_at)
            SELECT a.account_id,'BID_NOTICE_DEADLINE_REMINDER',n.id,
                'BID_NOTICE_DEADLINE_REMINDER:'||n.id||':'||to_char(n.bid_end_date AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"')||':'||r.offset_minutes,
                '마감 안내','성능 fixture','/bid-notices/'||n.id,?::timestamptz
            FROM account_bid_notice_alerts a JOIN bid_notices n ON n.id=a.bid_notice_id CROSS JOIN bid_deadline_reminder_rules r
            WHERE n.bid_end_date > ?::timestamptz
            """.trimIndent(),
            now,
            now,
        )
        jdbc.update(
            """
            INSERT INTO bid_deadline_reminder_deliveries(account_id,bid_notice_id,deadline_at,offset_minutes,rule_id,rule_revision,interval_value,interval_unit,scheduled_at,delivered_at,notification_id)
            SELECT a.account_id,n.id,n.bid_end_date,r.offset_minutes,r.id,r.revision,r.interval_value,r.interval_unit,
                n.bid_end_date-r.offset_minutes*interval '1 minute',?::timestamptz,a.id
            FROM account_notifications a JOIN bid_notices n ON n.id=a.resource_id
            JOIN bid_deadline_reminder_rules r ON a.deduplication_key=
                'BID_NOTICE_DEADLINE_REMINDER:'||n.id||':'||to_char(n.bid_end_date AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"')||':'||r.offset_minutes
            WHERE NOT (a.account_id=10000 AND n.id=1110000)
            """.trimIndent(),
            now,
        )
        // 두 미전달 사건은 notification도 제거하여 고아가 아닌 도달 가능한 상태로 측정한다.
        jdbc.execute(
            "DELETE FROM account_notifications a WHERE NOT EXISTS (SELECT 1 FROM bid_deadline_reminder_deliveries d WHERE d.notification_id=a.id)",
        )
        analyze()
        println("MAT176_SCALE ledgerSetupMillis=${(System.nanoTime() - ledgerStarted) / 1_000_000} counts=${counts()}")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_deadline_reminder_deliveries", Int::class.java)).isEqualTo(199998)
        candidate("mostly-delivered", true)
        // 마지막 남은 두 사건은 실제 delivery 경로의 별도 검증 대상. 여기서는 등록을 해제해 빈 후보 비용을 측정하지 않는다.
        // 정확히 같은 등록 집합을 유지하고 부족한 두 알림/ledger를 SQL로 연결한다.
        jdbc.update(
            """
            INSERT INTO account_notifications(account_id,type,resource_id,deduplication_key,title_snapshot,body_snapshot,action_path_snapshot,created_at)
            SELECT 10000,'BID_NOTICE_DEADLINE_REMINDER',1110000,'BID_NOTICE_DEADLINE_REMINDER:1110000:2026-09-05T12:01:00Z:'||r.offset_minutes,'마감','성능','/bid-notices/1110000',?::timestamptz
            FROM bid_deadline_reminder_rules r
            """.trimIndent(),
            now,
        )
        jdbc.update(
            """
            INSERT INTO bid_deadline_reminder_deliveries(account_id,bid_notice_id,deadline_at,offset_minutes,rule_id,rule_revision,interval_value,interval_unit,scheduled_at,delivered_at,notification_id)
            SELECT 10000,n.id,n.bid_end_date,r.offset_minutes,r.id,r.revision,r.interval_value,r.interval_unit,n.bid_end_date-r.offset_minutes*interval '1 minute',?::timestamptz,a.id
            FROM bid_notices n CROSS JOIN bid_deadline_reminder_rules r JOIN account_notifications a
                ON a.account_id=10000 AND a.deduplication_key='BID_NOTICE_DEADLINE_REMINDER:1110000:2026-09-05T12:01:00Z:'||r.offset_minutes
            WHERE n.id=1110000
            """.trimIndent(),
            now,
        )
        analyze()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_deadline_reminder_deliveries", Int::class.java)).isEqualTo(200000)
        candidate("all-delivered-empty", false)
        candidate("all-delivered-empty-repeat", false)
        println(
            "MAT176_SCALE sizes=${jdbc.queryForList(
                "SELECT relname,pg_total_relation_size(oid) bytes FROM pg_class WHERE relname IN ('bid_notices','account_bid_notice_alerts','account_notifications','bid_deadline_reminder_deliveries') ORDER BY relname",
            )}",
        )
    }

    private fun analyze() {
        for (table in listOf(
            "bid_notices",
            "bid_notice_user_publications",
            "accounts",
            "account_bid_notice_alerts",
            "bid_deadline_reminder_rules",
            "account_notifications",
            "bid_deadline_reminder_deliveries",
        )) {
            jdbc.execute("ANALYZE $table")
        }
    }

    private fun counts() =
        jdbc.queryForMap(
            "SELECT (SELECT count(*) FROM bid_notices) notices,(SELECT count(*) FROM account_bid_notice_alerts) follows,(SELECT count(*) FROM bid_deadline_reminder_deliveries) deliveries",
        )

    private fun explain(
        label: String,
        query: CapturedQuery,
    ) {
        println("MAT176_EXPLAIN phase=$label sql=${query.sql} binds=${query.bindings.toList()}")
        val rows = dsl.resultQuery("EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT) ${query.sql}", *query.bindings).queryTimeout(30).fetch()
        println("MAT176_EXPLAIN phase=$label\n${rows.joinToString("\n") { it.get(0).toString() }}")
    }

    private data class CapturedQuery(
        val sql: String,
        val bindings: Array<Any?>,
    )
}
