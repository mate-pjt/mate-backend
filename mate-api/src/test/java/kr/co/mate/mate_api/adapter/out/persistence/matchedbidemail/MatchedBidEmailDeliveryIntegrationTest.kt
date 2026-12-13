package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.matchedbidemail.MatchedBidEmailScheduler
import kr.co.mate.mate_api.application.port.input.matchedbidemail.DeliverMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailProcessLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailClaim
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailReason
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailResult
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.application.service.matchedbidemail.MatchedBidEmailDeliveryTransactionService
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailRetryPolicy
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.conf.ParamType
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, MatchedBidEmailDeliveryIntegrationTest.Configuration::class)
class MatchedBidEmailDeliveryIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transaction: TransactionTemplate

    @Autowired private lateinit var delivery: DeliverMatchedBidEmailUseCase

    @Autowired private lateinit var process: ProcessMatchedBidEmailUseCase

    @Autowired private lateinit var context: ApplicationContext

    @Autowired private lateinit var stages: MatchedBidEmailDeliveryTransactionService

    @Autowired private lateinit var serializer: MatchedBidEmailSnapshotSerializer

    @Autowired private lateinit var clock: MutableClock

    @Autowired private lateinit var mail: RecordingMail

    @Autowired private lateinit var adapter: MatchedBidEmailDeliveryPersistenceAdapter

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var mapper: ObjectMapper

    private val window = MatchedBidEmailWindow(LocalDate.parse("2026-09-06"))
    private val db = MatchedBidEmailDatabaseLimits(Duration.ofSeconds(2), Duration.ofMillis(150))
    private val retry = MatchedBidEmailRetryPolicy()

    @BeforeEach
    fun reset() {
        listOf(
            "matched_bid_email_attempts",
            "account_matched_bid_email_items",
            "account_matched_bid_email_jobs",
            "matched_bid_email_campaign_notices",
            "matched_bid_email_campaigns",
            "account_matched_bid_email_settings",
            "bid_notice_user_publications",
            "bid_notice_user_publication_requirements",
            "bid_notices",
        ).forEach { jdbc.execute("DELETE FROM $it") }
        clock.set(window.end.plusSeconds(60))
        mail.calls.clear()
        mail.outcome = MatchedBidEmailSendOutcome.ACCEPTED
        mail.reason = null
        mail.onSend = {}
    }

    @Test
    fun `실제 proxy는 외부 transaction 호출을 모든 변경과 SMTP 전에 거부한다`() {
        val job = ready()
        assertThrows<IllegalTransactionStateException> { transaction.executeWithoutResult { delivery.deliver(limits()) } }
        assertThat(status(job)).isEqualTo("READY")
        assertThat(mail.calls).isEmpty()
        assertThat(countAttempts(job)).isZero()
        assertThat(delivery.deliver(limits()).recorded).isEqualTo(1)
        assertThat(status(job)).isEqualTo("SENT")
        assertThat(mail.calls).hasSize(1)
    }

    @Test
    fun `두 작업자는 같은 READY를 확보하지 않으며 만료 뒤 옛 token은 시작할 수 없다`() {
        val job = ready()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val results =
                (1..2)
                    .map { executor.submit<MatchedBidEmailClaim?> { stages.claim(limits(), emptySet()) } }
                    .map { it.get(5, TimeUnit.SECONDS) }
            assertThat(results.filterNotNull()).hasSize(1)
        } finally {
            executor.shutdownNow()
        }
        clock.set(clock.instant().plusSeconds(61))
        val old = stages.claim(limits(), emptySet())!!
        clock.set(clock.instant().plusSeconds(61))
        val fresh = stages.claim(limits(), emptySet())!!
        assertThat(stages.begin(old, limits())).isNull()
        assertThat(stages.begin(fresh, limits())).isNotNull()
        assertThat(status(job)).isEqualTo("SENDING")
        assertThat(countAttempts(job)).isEqualTo(1)
    }

    @Test
    fun `시작 전 OFF 비활성 삭제와 공개 카드 제거를 확인하고 현재 대체 수신처를 저장한다`() {
        val off = ready()
        val inactive = ready()
        val deleted = ready()
        val empty = ready()
        val alternate = ready()
        jdbc.update(
            "UPDATE account_matched_bid_email_settings SET enabled=false WHERE account_id=(SELECT account_id FROM account_matched_bid_email_jobs WHERE id=?)",
            off,
        )
        jdbc.update(
            "UPDATE accounts SET status='SUSPENDED' WHERE id=(SELECT account_id FROM account_matched_bid_email_jobs WHERE id=?)",
            inactive,
        )
        jdbc.update(
            "UPDATE accounts SET deleted_at=now() WHERE id=(SELECT account_id FROM account_matched_bid_email_jobs WHERE id=?)",
            deleted,
        )
        jdbc.update(
            "UPDATE bid_notices SET deleted_at=now() WHERE id IN (SELECT bid_notice_id FROM account_matched_bid_email_items WHERE job_id=?)",
            empty,
        )
        jdbc.update(
            "INSERT INTO account_notification_email_settings(account_id,alternate_email,recipient_type,created_at,updated_at) SELECT account_id,'verified@example.com','ALTERNATE_EMAIL',now(),now() FROM account_matched_bid_email_jobs WHERE id=?",
            alternate,
        )
        val result = delivery.deliver(limits())
        assertThat(result.started).isEqualTo(1)
        assertThat(listOf(off, inactive, deleted).map(::status)).containsOnly("INELIGIBLE")
        assertThat(status(empty)).isEqualTo("SKIPPED_EMPTY")
        assertThat(
            mail.calls
                .single()
                .recipient.value,
        ).isEqualTo("verified@example.com")
        assertThat(
            jdbc.queryForObject("SELECT recipient_email FROM matched_bid_email_attempts WHERE job_id=?", String::class.java, alternate),
        ).isEqualTo("verified@example.com")
    }

    @Test
    @DisplayName("한국 시각으로 다음 날 재시도해도 회차 날짜를 유지하고 발송 시점의 공고번호와 참가 지역을 남긴다")
    fun deliver_retriesAfterPublication_recordsEachListing() {
        val job = ready()
        val id =
            jdbc.queryForObject(
                "SELECT bid_notice_id FROM account_matched_bid_email_items WHERE job_id=?",
                Long::class.java,
                job,
            )!!
        jdbc.update("UPDATE bid_notices SET bid_ntce_no='R25BK01252718',bid_ntce_ord='000' WHERE id=?", id)
        mail.outcome = MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED
        delivery.deliver(limits())
        val run =
            jdbc.queryForObject(
                "INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end,status,started_at) VALUES (?,'MANUAL_REPAIR',now(),now(),'RUNNING',now()) RETURNING id",
                Long::class.java,
                UUID.randomUUID().toString(),
            )!!
        jdbc.update(
            "INSERT INTO bid_notice_participation_region_publications(bid_notice_id,outcome,collection_run_id,published_at) VALUES (?,'NO_ROWS',?,now())",
            id,
            run,
        )
        clock.set(window.expiresAt.minus(Duration.ofMinutes(5)))
        mail.outcome = MatchedBidEmailSendOutcome.ACCEPTED
        delivery.deliver(limits())

        assertThat(mail.calls).hasSize(2)
        assertThat(mail.calls.map { it.deliveryDate }).containsOnly(window.deliveryDate)
        assertThat(mail.calls.map { it.listings.getValue(id).noticeNumber }).containsOnly("R25BK01252718-000")
        assertThat(mail.calls.map { it.listings.getValue(id).region }).containsExactly("-", "지역 제한 없음")
        assertThat(
            jdbc.queryForList(
                """
                SELECT payload_snapshot->>'deliveryDate' AS delivery_date,
                       payload_snapshot->'listings'->?->>'noticeNumber' AS number,
                       payload_snapshot->'listings'->?->>'region' AS region
                FROM matched_bid_email_attempts WHERE job_id=? ORDER BY attempt_no
                """.trimIndent(),
                id.toString(),
                id.toString(),
                job,
            ),
        ).containsExactly(
            mapOf("delivery_date" to "2026-09-06", "number" to "R25BK01252718-000", "region" to "-"),
            mapOf("delivery_date" to "2026-09-06", "number" to "R25BK01252718-000", "region" to "지역 제한 없음"),
        )
    }

    @Test
    fun `명확한 일시 미접수만 최대 3회이며 현재 필터나 본문은 재조회하지 않는다`() {
        val job = ready()
        mail.outcome = MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED
        delivery.deliver(limits())
        assertThat(status(job)).isEqualTo("RETRY_WAIT")
        delivery.deliver(limits())
        assertThat(mail.calls).hasSize(1)
        jdbc.update("UPDATE bid_notices SET notice_name='바뀐 제목'")
        clock.set(clock.instant().plusSeconds(30))
        delivery.deliver(limits())
        clock.set(clock.instant().plusSeconds(120))
        delivery.deliver(limits())
        assertThat(status(job)).isEqualTo("FAILED")
        assertThat(countAttempts(job)).isEqualTo(3)
        assertThat(mail.calls).hasSize(3)
        assertThat(mail.calls.flatMap { it.cards }.map { it.noticeName }).containsOnly("저장된 공고")
    }

    @Test
    fun `옛 회차 SENDING도 UNKNOWN 정리하며 같은 시도 Accepted만 늦게 SENT로 닫는다`() {
        val job = ready()
        val attempt = stages.begin(stages.claim(limits(), emptySet())!!, limits())!!
        val unstarted = ready()
        clock.set(window.expiresAt)
        assertThat(stages.cleanup(limits())).isEqualTo(2)
        assertThat(status(job)).isEqualTo("UNKNOWN")
        assertThat(status(unstarted)).isEqualTo("EXPIRED")
        assertThat(
            stages.finish(
                attempt,
                MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED),
                retry.decide(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED, 1, clock.instant(), window),
                clock.instant(),
                db,
            ),
        ).isFalse()
        assertThat(
            stages.finish(
                attempt,
                MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.ACCEPTED),
                retry.decide(MatchedBidEmailSendOutcome.ACCEPTED, 1, clock.instant(), window),
                clock.instant(),
                db,
            ),
        ).isTrue()
        assertThat(status(job)).isEqualTo("SENT")
        assertThat(mail.calls).isEmpty()
    }

    @Test
    fun `오래되지 않은 SENDING은 회차가 넘어도 즉시 미접수나 만료로 바꾸지 않는다`() {
        clock.set(window.expiresAt.minusSeconds(1))
        val job = ready()
        stages.begin(stages.claim(limits(), emptySet())!!, limits())!!
        clock.set(window.expiresAt)
        assertThat(stages.cleanup(limits())).isZero()
        assertThat(status(job)).isEqualTo("SENDING")
        clock.set(clock.instant().plusSeconds(120))
        assertThat(stages.cleanup(limits())).isEqualTo(1)
        assertThat(status(job)).isEqualTo("UNKNOWN")
    }

    @Test
    fun `확정 후 예산과 회차가 지나면 현재 호출 결과만 기록하고 다음 READY는 시작하지 않는다`() {
        val job = ready()
        val next = ready()
        mail.onSend = { clock.set(window.expiresAt) }
        val result = delivery.deliver(limits())
        assertThat(result.started).isEqualTo(1)
        assertThat(result.recorded).isEqualTo(1)
        assertThat(status(job)).isEqualTo("SENT")
        assertThat(status(next)).isEqualTo("READY")
    }

    @Test
    fun `generic 오류는 UNKNOWN으로 닫고 다음 실행에서도 SMTP를 반복하지 않는다`() {
        val job = ready()
        mail.onSend = { error("private mail failure") }
        delivery.deliver(limits())
        delivery.deliver(limits())
        assertThat(status(job)).isEqualTo("UNKNOWN")
        assertThat(mail.calls).hasSize(1)
    }

    @Test
    fun `완료 저장 두 번 rollback 뒤에도 같은 시도만 기록하고 SMTP는 한 번이다`() {
        val job = ready()
        jdbc.execute("CREATE SEQUENCE delivery_finish_fixture_seq")
        jdbc.execute(
            """
            CREATE FUNCTION delivery_finish_fixture_fail() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
            BEGIN
              IF NEW.status='SENT' AND nextval('delivery_finish_fixture_seq')<=2 THEN
                RAISE EXCEPTION 'isolated completion failure';
              END IF;
              RETURN NEW;
            END; ${'$'}${'$'}
            """.trimIndent(),
        )
        jdbc.execute(
            "CREATE TRIGGER delivery_finish_fixture_trigger BEFORE UPDATE ON account_matched_bid_email_jobs FOR EACH ROW EXECUTE FUNCTION delivery_finish_fixture_fail()",
        )
        try {
            val result = delivery.deliver(limits())
            assertThat(result.recorded).isEqualTo(1)
            assertThat(status(job)).isEqualTo("SENT")
            assertThat(mail.calls).hasSize(1)
            assertThat(countAttempts(job)).isEqualTo(1)
            assertThat(jdbc.queryForObject("SELECT last_value FROM delivery_finish_fixture_seq", Long::class.java)).isEqualTo(3)
            assertThat(
                jdbc.queryForObject("SELECT status FROM matched_bid_email_attempts WHERE job_id=?", String::class.java, job),
            ).isEqualTo("ACCEPTED")
        } finally {
            jdbc.execute("DROP TRIGGER delivery_finish_fixture_trigger ON account_matched_bid_email_jobs")
            jdbc.execute("DROP FUNCTION delivery_finish_fixture_fail()")
            jdbc.execute("DROP SEQUENCE delivery_finish_fixture_seq")
        }
    }

    @Test
    fun `같은 영구 미접수도 크기 렌더링 SMTP 거절 원인은 구별하여 저장한다`() {
        listOf(
            MatchedBidEmailMailReason.MIME_TOO_LARGE,
            MatchedBidEmailMailReason.MIME_RENDERING_FAILED,
            MatchedBidEmailMailReason.SMTP_PERMANENT_REJECTION,
        ).forEach { reason ->
            val job = ready()
            mail.outcome = MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED
            mail.reason = reason
            val result = delivery.deliver(limits())
            assertThat(result.recorded).isEqualTo(1)
            assertThat(status(job)).isEqualTo("FAILED")
            assertThat(jdbc.queryForObject("SELECT error_kind FROM account_matched_bid_email_jobs WHERE id=?", String::class.java, job))
                .isEqualTo(reason.name)
            assertThat(jdbc.queryForObject("SELECT error_kind FROM matched_bid_email_attempts WHERE job_id=?", String::class.java, job))
                .isEqualTo(reason.name)
        }
    }

    @Test
    fun `공개 ID와 카드 ID가 다르면 시작을 거부하고 숨김 손상 내용은 파싱하지 않는다`() {
        val mismatch = ready()
        val hidden = ready()
        jdbc.update(
            "UPDATE account_matched_bid_email_items SET notice_snapshot=jsonb_set(notice_snapshot,'{bidNoticeId}','99999999') WHERE job_id=?",
            mismatch,
        )
        jdbc.update(
            "UPDATE account_matched_bid_email_items SET notice_snapshot='{\"schemaVersion\":1,\"classifications\":[]}'::jsonb WHERE job_id=?",
            hidden,
        )
        jdbc.update(
            "UPDATE bid_notices SET deleted_at=now() WHERE id IN (SELECT bid_notice_id FROM account_matched_bid_email_items WHERE job_id=?)",
            hidden,
        )
        val result = delivery.deliver(limits())
        assertThat(result.started).isZero()
        assertThat(result.failed).isEqualTo(1)
        assertThat(status(mismatch)).isEqualTo("CLAIMED")
        assertThat(status(hidden)).isEqualTo("SKIPPED_EMPTY")
        assertThat(mail.calls).isEmpty()
        assertThat(countAttempts(mismatch)).isZero()
    }

    @Test
    fun `다년치 완료 2만 작업에서 실제 확보 정리 SQL의 검사 범위를 확인한다`() {
        ready()
        val sending = stages.begin(stages.claim(limits(), emptySet())!!, limits())!!
        ready()
        val temporary = stages.begin(stages.claim(limits(), emptySet())!!, limits())!!
        stages.finish(
            temporary,
            MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED),
            retry.decide(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED, 1, clock.instant(), window),
            clock.instant(),
            db,
        )
        ready()
        stages.claim(limits(), emptySet())!!
        ready()
        val prefix = UUID.randomUUID().toString()
        val owners =
            jdbc.queryForList(
                "INSERT INTO accounts(email,status) SELECT ?||'-'||n||'@example.com','ACTIVE' FROM generate_series(1,20) n RETURNING id",
                Long::class.java,
                prefix,
            )
        val cap = owners.max()
        jdbc.update(
            """
            INSERT INTO matched_bid_email_campaigns(delivery_date,window_start,window_end,prepared_at,account_id_upper_bound)
            SELECT d,((d-1)+TIME '08:30') AT TIME ZONE 'Asia/Seoul',(d+TIME '08:30') AT TIME ZONE 'Asia/Seoul',
                (d+TIME '08:30') AT TIME ZONE 'Asia/Seoul',?
            FROM (SELECT ?::date-n AS d FROM generate_series(1,1000) n) days
            """.trimIndent(),
            cap,
            window.deliveryDate,
        )
        jdbc.update(
            """
            INSERT INTO account_matched_bid_email_jobs(campaign_id,account_id,status,created_at,updated_at,completed_at)
            SELECT c.id,a.id,'FAILED',c.window_end,c.window_end,c.window_end FROM matched_bid_email_campaigns c
            CROSS JOIN accounts a WHERE c.delivery_date<?::date AND a.id BETWEEN ? AND ?
            """.trimIndent(),
            window.deliveryDate,
            owners.min(),
            cap,
        )
        jdbc.update(
            """
            INSERT INTO account_matched_bid_email_jobs(campaign_id,account_id,status,created_at,updated_at)
            SELECT c.id,?,'PENDING',c.window_end,c.window_end FROM matched_bid_email_campaigns c WHERE c.delivery_date=?::date
            """.trimIndent(),
            jdbc.queryForObject("SELECT account_id FROM account_matched_bid_email_jobs WHERE id=?", Long::class.java, sending.jobId),
            window.deliveryDate.minusDays(1),
        )
        clock.set(clock.instant().plusSeconds(121))
        jdbc.execute("ANALYZE account_matched_bid_email_jobs")
        jdbc.execute("ANALYZE matched_bid_email_campaigns")
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM account_matched_bid_email_jobs WHERE status='FAILED'", Long::class.java),
        ).isEqualTo(20000)
        transaction.executeWithoutResult {
            adapter.limit(db)
            val queries =
                mapOf(
                    "claim" to adapter.claimSelection(window, clock.instant(), emptySet()),
                    "cleanup" to adapter.cleanupSelection(clock.instant(), Duration.ofMinutes(2), 10),
                )
            val examined =
                queries.mapValues { (label, query) ->
                    val sql = query.getSQL(ParamType.INLINED)
                    val json =
                        dsl
                            .fetch("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) $sql")
                            .first()
                            .get(0)
                            .toString()
                    println("MAT178 delivery $label completed=20000 active=5\n$json")
                    val nodes = nodes(mapper.readTree(json).get(0).get("Plan"))
                    val work =
                        nodes.filter { it.get("Relation Name")?.stringValue() == "account_matched_bid_email_jobs" }.sumOf {
                            val rows = it.get("Actual Rows").doubleValue() + (it.get("Rows Removed by Filter")?.doubleValue() ?: 0.0)
                            rows * it.get("Actual Loops").doubleValue()
                        }
                    println("MAT178 delivery $label examinedJobRowsWithLoops=$work")
                    work
                }
            assertThat(examined.values).allSatisfy { assertThat(it).isLessThanOrEqualTo(100.0) }
        }
    }

    @Test
    fun `최상위 process 실제 proxy도 외부 transaction을 거부하고 test YAML은 scheduler를 끈다`() {
        val job = ready()
        assertThrows<IllegalTransactionStateException> {
            transaction.executeWithoutResult {
                process.process(
                    ProcessMatchedBidEmailCommand(
                        MatchedBidEmailProcessLimits(),
                        MatchedBidEmailOrigin("https://example.com"),
                        Email.of("sender@example.com"),
                    ),
                )
            }
        }
        assertThat(status(job)).isEqualTo("READY")
        assertThat(mail.calls).isEmpty()
        assertThat(context.environment.getProperty("mate.matched-bid-email.scheduler-enabled")).isEqualTo("false")
        assertThat(context.getBeansOfType(MatchedBidEmailScheduler::class.java)).isEmpty()
    }

    @Test
    fun finish_previousAttemptCannotOverwriteNewAttemptAndReplayIsReadOnly() {
        val job = ready()
        val first = stages.begin(stages.claim(limits(), emptySet())!!, limits())!!
        val temporary = MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED)
        val firstDecision = retry.decide(temporary.outcome, 1, clock.instant(), window)
        assertThat(stages.finish(first, temporary, firstDecision, clock.instant(), db)).isTrue()
        clock.set(clock.instant().plusSeconds(30))
        val second = stages.begin(stages.claim(limits(), emptySet())!!, limits())!!
        val before = jdbc.queryForMap("SELECT * FROM account_matched_bid_email_jobs WHERE id=?", job)
        val attemptsBefore = jdbc.queryForList("SELECT * FROM matched_bid_email_attempts WHERE job_id=? ORDER BY attempt_no", job)
        val accepted = MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.ACCEPTED)
        assertThat(
            stages.finish(first, accepted, retry.decide(accepted.outcome, 1, clock.instant(), window), clock.instant(), db),
        ).isFalse()
        assertThat(stages.finish(first, temporary, firstDecision, clock.instant(), db)).isTrue()
        assertThat(jdbc.queryForMap("SELECT * FROM account_matched_bid_email_jobs WHERE id=?", job)).isEqualTo(before)
        assertThat(
            jdbc.queryForList("SELECT * FROM matched_bid_email_attempts WHERE job_id=? ORDER BY attempt_no", job),
        ).isEqualTo(attemptsBefore)
        assertThat(second.token).isNotEqualTo(first.token)
        assertThat(
            stages.finish(second, accepted, retry.decide(accepted.outcome, 2, clock.instant(), window), clock.instant(), db),
        ).isTrue()
        val completed = jdbc.queryForMap("SELECT * FROM account_matched_bid_email_jobs WHERE id=?", job)
        clock.set(clock.instant().plusSeconds(10))
        assertThat(
            stages.finish(second, accepted, retry.decide(accepted.outcome, 2, clock.instant(), window), clock.instant(), db),
        ).isTrue()
        assertThat(jdbc.queryForMap("SELECT * FROM account_matched_bid_email_jobs WHERE id=?", job)).isEqualTo(completed)
        assertThat(status(job)).isEqualTo("SENT")
        assertThat(countAttempts(job)).isEqualTo(2)
    }

    @Test
    fun deliver_allCompletionWritesFail_noResendAndOnlySameAttemptRecovers() {
        val job = ready()
        jdbc.execute("CREATE SEQUENCE independent_finish_failures")
        jdbc.execute(
            """
            CREATE FUNCTION independent_finish_failure() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
            BEGIN
              IF NEW.status='SENT' THEN
                PERFORM nextval('independent_finish_failures');
                RAISE EXCEPTION 'isolated failure';
              END IF;
              RETURN NEW;
            END; ${'$'}${'$'}
            """.trimIndent(),
        )
        jdbc.execute(
            "CREATE TRIGGER independent_finish_failure BEFORE UPDATE ON account_matched_bid_email_jobs FOR EACH ROW EXECUTE FUNCTION independent_finish_failure()",
        )
        try {
            val result = delivery.deliver(limits())
            assertThat(result.started).isEqualTo(1)
            assertThat(result.recorded).isZero()
            assertThat(result.failed).isEqualTo(1)
            assertThat(status(job)).isEqualTo("SENDING")
            assertThat(
                jdbc.queryForObject("SELECT status FROM matched_bid_email_attempts WHERE job_id=?", String::class.java, job),
            ).isEqualTo("SENDING")
            assertThat(jdbc.queryForObject("SELECT last_value FROM independent_finish_failures", Long::class.java)).isEqualTo(3)
        } finally {
            jdbc.execute("DROP TRIGGER independent_finish_failure ON account_matched_bid_email_jobs")
            jdbc.execute("DROP FUNCTION independent_finish_failure()")
            jdbc.execute("DROP SEQUENCE independent_finish_failures")
        }
        assertThat(delivery.deliver(limits()).started).isZero()
        clock.set(clock.instant().plusSeconds(121))
        assertThat(delivery.deliver(limits()).started).isZero()
        assertThat(status(job)).isEqualTo("UNKNOWN")
        val row = jdbc.queryForMap("SELECT token,attempt_no FROM matched_bid_email_attempts WHERE job_id=?", job)
        val attempt =
            kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailAttempt(
                job,
                row["attempt_no"] as Int,
                row["token"] as UUID,
                window,
                mail.calls.single(),
            )
        val accepted = MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.ACCEPTED)
        val wrong =
            kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailAttempt(
                job,
                attempt.attemptNo,
                UUID.randomUUID(),
                window,
                attempt.payload,
            )
        val decision = retry.decide(accepted.outcome, attempt.attemptNo, clock.instant(), window)
        assertThat(stages.finish(wrong, accepted, decision, clock.instant(), db)).isFalse()
        assertThat(stages.finish(attempt, accepted, decision, clock.instant(), db)).isTrue()
        assertThat(delivery.deliver(limits()).started).isZero()
        assertThat(status(job)).isEqualTo("SENT")
        assertThat(countAttempts(job)).isEqualTo(1)
        assertThat(mail.calls).hasSize(1)
    }

    @Test
    fun deliver_attemptInsertFailure_rollsBackSendingAndNeverCallsMail() {
        val job = ready()
        jdbc.execute(
            """
            CREATE FUNCTION independent_begin_failure() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
            BEGIN RAISE EXCEPTION 'isolated attempt insert failure'; END; ${'$'}${'$'}
            """.trimIndent(),
        )
        jdbc.execute(
            "CREATE TRIGGER independent_begin_failure BEFORE INSERT ON matched_bid_email_attempts FOR EACH ROW EXECUTE FUNCTION independent_begin_failure()",
        )
        try {
            val result = delivery.deliver(limits())
            assertThat(result.started).isZero()
            assertThat(result.failed).isEqualTo(1)
            assertThat(status(job)).isEqualTo("CLAIMED")
            assertThat(countAttempts(job)).isZero()
            assertThat(
                jdbc.queryForObject("SELECT attempt_count FROM account_matched_bid_email_jobs WHERE id=?", Int::class.java, job),
            ).isZero()
            assertThat(mail.calls).isEmpty()
        } finally {
            jdbc.execute("DROP TRIGGER independent_begin_failure ON matched_bid_email_attempts")
            jdbc.execute("DROP FUNCTION independent_begin_failure()")
        }
        clock.set(clock.instant().plusSeconds(61))
        assertThat(delivery.deliver(limits()).started).isEqualTo(1)
        assertThat(status(job)).isEqualTo("SENT")
        assertThat(countAttempts(job)).isEqualTo(1)
        assertThat(mail.calls).hasSize(1)
    }

    private fun nodes(node: JsonNode): List<JsonNode> =
        listOf(node) +
            node
                .get("Plans")
                ?.toList()
                .orEmpty()
                .flatMap(::nodes)

    private fun limits() =
        MatchedBidEmailDeliveryLimits(
            10,
            10,
            clock.instant().plusSeconds(30),
            db,
            Duration.ofSeconds(60),
            Duration.ofMinutes(2),
            MatchedBidEmailOrigin("https://example.com"),
            Email.of("sender@example.com"),
            5L * 1024 * 1024,
        )

    private fun ready(): Long {
        val now = clock.instant().atOffset(ZoneOffset.UTC)
        val owner =
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "${UUID.randomUUID()}@example.com",
            )!!
        jdbc.update(
            "INSERT INTO account_matched_bid_email_settings(account_id,enabled,created_at,updated_at) VALUES (?,true,?,?)",
            owner,
            now,
            now,
        )
        val campaign =
            jdbc.queryForObject(
                "INSERT INTO matched_bid_email_campaigns(delivery_date,window_start,window_end,prepared_at,account_id_upper_bound) VALUES (?,?,?,?,?) ON CONFLICT(delivery_date) DO UPDATE SET account_id_upper_bound=EXCLUDED.account_id_upper_bound RETURNING id",
                Long::class.java,
                window.deliveryDate,
                window.start.atOffset(ZoneOffset.UTC),
                window.end.atOffset(ZoneOffset.UTC),
                now,
                owner,
            )!!
        val job =
            jdbc.queryForObject(
                "INSERT INTO account_matched_bid_email_jobs(campaign_id,account_id,status,filter_snapshot,recommendation_queried_at,created_at,updated_at) VALUES (?,?,'READY','{\"schemaVersion\":1}'::jsonb,?,?,?) RETURNING id",
                Long::class.java,
                campaign,
                owner,
                now,
                now,
                now,
            )!!
        val notice =
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES (?,'0','현재 공고','CONSTRUCTION','NORMAL') RETURNING id",
                Long::class.java,
                UUID.randomUUID().toString().take(20),
            )!!
        jdbc.update(
            "INSERT INTO bid_notice_user_publications(bid_notice_id,published_at,first_available_at) VALUES (?,?,?)",
            notice,
            window.start.atOffset(ZoneOffset.UTC),
            window.start.atOffset(ZoneOffset.UTC),
        )
        val card =
            MatchedBidEmailCard(notice, "저장된 공고", BidType.CONSTRUCTION, null, null, null, listOf(MatchedBidEmailClassification(null, null)))
        jdbc.update(
            "INSERT INTO account_matched_bid_email_items(job_id,bid_notice_id,notice_snapshot) VALUES (?,?,?::jsonb)",
            job,
            notice,
            serializer.writeCard(card),
        )
        return job
    }

    private fun status(job: Long) =
        jdbc.queryForObject("SELECT status FROM account_matched_bid_email_jobs WHERE id=?", String::class.java, job)

    private fun countAttempts(job: Long) =
        jdbc.queryForObject("SELECT count(*) FROM matched_bid_email_attempts WHERE job_id=?", Long::class.java, job)

    @TestConfiguration
    class Configuration {
        @Bean @Primary
        fun deliveryClock() = MutableClock()

        @Bean @Primary
        fun deliveryMail() = RecordingMail()
    }

    class MutableClock : Clock() {
        private val current = AtomicReference(Instant.EPOCH)

        fun set(now: Instant) {
            current.set(now)
        }

        override fun instant(): Instant = current.get()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }

    class RecordingMail : MatchedBidEmailMailPort {
        val calls = mutableListOf<MatchedBidEmailPayload>()
        var outcome = MatchedBidEmailSendOutcome.ACCEPTED
        var reason: MatchedBidEmailMailReason? = null
        var onSend: () -> Unit = {}

        override fun send(
            payload: MatchedBidEmailPayload,
            maxMimeBytes: Long,
        ): MatchedBidEmailMailResult {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()
            calls.add(payload)
            onSend()
            return reason?.let { MatchedBidEmailMailResult(outcome, it) } ?: MatchedBidEmailMailResult(outcome)
        }
    }
}
