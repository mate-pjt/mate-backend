package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.DeliverMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryLimits
import kr.co.mate.mate_api.application.port.input.notificationemail.ChangeNotificationEmailRecipientCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.ChangeNotificationEmailRecipientUseCase
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailAttempt
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailClaim
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailResult
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.application.service.matchedbidemail.MatchedBidEmailDeliveryTransactionService
import kr.co.mate.mate_api.application.service.notificationemail.NotificationEmailConfirmationOutcome
import kr.co.mate.mate_api.application.service.notificationemail.NotificationEmailVerificationTransactionService
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, MatchedBidEmailRecipientConcurrencyIntegrationTest.Configuration::class)
@Timeout(30)
class MatchedBidEmailRecipientConcurrencyIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var tx: TransactionTemplate

    @Autowired private lateinit var stages: MatchedBidEmailDeliveryTransactionService

    @Autowired private lateinit var delivery: DeliverMatchedBidEmailUseCase

    @Autowired private lateinit var verification: NotificationEmailVerificationTransactionService

    @Autowired private lateinit var recipients: ChangeNotificationEmailRecipientUseCase

    @Autowired private lateinit var settings: ChangeMatchedBidEmailSettingUseCase

    @Autowired private lateinit var serializer: MatchedBidEmailSnapshotSerializer

    @Autowired private lateinit var clock: MutableClock

    @Autowired private lateinit var mail: RecordingMail
    private val window = MatchedBidEmailWindow(LocalDate.parse("2026-09-06"))

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE accounts, bid_notices RESTART IDENTITY CASCADE")
        jdbc.execute("TRUNCATE matched_bid_email_campaigns RESTART IDENTITY CASCADE")
        clock.now.set(window.end.plusSeconds(60))
        mail.calls.clear()
        mail.inspect = {}
    }

    @ParameterizedTest
    @ValueSource(strings = ["CONFIRM", "SIGNUP", "OFF"])
    fun begin_committedRecipientMutationWinsAccountLock_usesLatestEligibility(mode: String) {
        val claim = ready()
        val challenge = verification.prepareStart(claim.accountId, Email.of("verified@example.com"))
        if (mode == "SIGNUP") {
            assertThat(verification.confirm(claim.accountId, challenge.verificationId, challenge.code))
                .isInstanceOf(NotificationEmailConfirmationOutcome.Verified::class.java)
        }
        val attempt =
            race(claim, mutation = {
                when (mode) {
                    "CONFIRM" ->
                        assertThat(verification.confirm(claim.accountId, challenge.verificationId, challenge.code))
                            .isInstanceOf(NotificationEmailConfirmationOutcome.Verified::class.java)
                    "SIGNUP" ->
                        recipients.change(
                            ChangeNotificationEmailRecipientCommand(claim.accountId, NotificationEmailRecipientType.SIGNUP_EMAIL),
                        )
                    "OFF" -> settings.change(ChangeMatchedBidEmailSettingCommand(claim.accountId, false))
                }
            })
        if (mode == "OFF") {
            assertThat(attempt).isNull()
            assertThat(status(claim.jobId)).isEqualTo("INELIGIBLE")
            assertThat(attempts(claim.jobId)).isZero()
        } else {
            val expected = if (mode == "CONFIRM") "verified@example.com" else "signup@example.com"
            assertThat(requireNotNull(attempt).payload.recipient.value).isEqualTo(expected)
            assertThat(
                jdbc.queryForObject(
                    "SELECT recipient_email FROM matched_bid_email_attempts WHERE job_id=?",
                    String::class.java,
                    claim.jobId,
                ),
            ).isEqualTo(expected)
        }
        assertThat(mail.calls).isEmpty()
    }

    @Test
    fun begin_unconfirmedChallenge_neverUsesItsAddress() {
        val claim = ready()
        verification.prepareStart(claim.accountId, Email.of("unverified@example.com"))
        assertThat(requireNotNull(stages.begin(claim, limits())).payload.recipient.value).isEqualTo("signup@example.com")
    }

    @ParameterizedTest
    @ValueSource(strings = ["LEASE", "DEADLINE"])
    fun begin_clockExpiresWhileAccountLocked_neverCreatesAttempt(boundary: String) {
        val claim = ready()
        val limits = limits()
        val attempt =
            race(claim, limits, mutation = {
                jdbc.queryForObject("SELECT id FROM accounts WHERE id=? FOR UPDATE", Long::class.java, claim.accountId)
            }, afterWait = {
                clock.now.set(if (boundary == "LEASE") claim.expiresAt else limits.deadline)
            })
        assertThat(attempt).isNull()
        assertThat(status(claim.jobId)).isEqualTo("CLAIMED")
        assertThat(attempts(claim.jobId)).isZero()
        assertThat(mail.calls).isEmpty()
    }

    @Test
    fun deliver_partialDeletedCards_keepsRemainingSnapshotAndReleasesAccountLock() {
        val claim = ready()
        val survivor = addCard(claim.jobId, "보존된 제목")
        jdbc.update("UPDATE bid_notices SET deleted_at=now() WHERE id<>?", survivor)
        clock.now.set(claim.expiresAt)
        mail.inspect = {
            val executor = Executors.newSingleThreadExecutor()
            try {
                executor
                    .submit {
                        tx.executeWithoutResult {
                            assertThat(
                                jdbc.queryForObject(
                                    "SELECT id FROM accounts WHERE id=? FOR UPDATE NOWAIT",
                                    Long::class.java,
                                    claim.accountId,
                                ),
                            ).isEqualTo(claim.accountId)
                        }
                    }.get(5, TimeUnit.SECONDS)
            } finally {
                executor.shutdownNow()
                check(executor.awaitTermination(5, TimeUnit.SECONDS))
            }
        }
        assertThat(delivery.deliver(limits()).recorded).isEqualTo(1)
        assertThat(
            mail.calls
                .single()
                .cards
                .map { it.bidNoticeId },
        ).containsExactly(survivor)
        assertThat(
            mail.calls
                .single()
                .cards
                .single()
                .noticeName,
        ).isEqualTo("보존된 제목")
        assertThat(status(claim.jobId)).isEqualTo("SENT")
    }

    /** 변경 transaction의 잠금 대기를 DB에서 관찰한 뒤에만 commit을 허용한다. */
    private fun race(
        claim: MatchedBidEmailClaim,
        limits: MatchedBidEmailDeliveryLimits = limits(),
        mutation: () -> Unit,
        afterWait: () -> Unit = {},
    ): MatchedBidEmailAttempt? {
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holderPid = AtomicInteger()
        val executor = Executors.newFixedThreadPool(2)
        val holder =
            executor.submit {
                tx.executeWithoutResult {
                    mutation()
                    holderPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                    held.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }
        try {
            check(held.await(5, TimeUnit.SECONDS))
            val begin = executor.submit<MatchedBidEmailAttempt?> { stages.begin(claim, limits) }
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            var blocked = false
            while (!blocked && System.nanoTime() < until) {
                blocked = jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND ?=ANY(pg_blocking_pids(pid)))",
                    Boolean::class.java,
                    holderPid.get(),
                ) == true
                Thread.yield()
            }
            assertThat(blocked).isTrue()
            assertThat(begin.isDone).isFalse()
            afterWait()
            release.countDown()
            holder.get(5, TimeUnit.SECONDS)
            return begin.get(5, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            try {
                holder.get(5, TimeUnit.SECONDS)
            } finally {
                executor.shutdownNow()
                check(executor.awaitTermination(5, TimeUnit.SECONDS))
            }
        }
    }

    private fun ready(): MatchedBidEmailClaim {
        val now = clock.instant().atOffset(ZoneOffset.UTC)
        val owner =
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES ('signup@example.com','ACTIVE') RETURNING id",
                Long::class.java,
            )!!
        settings.change(ChangeMatchedBidEmailSettingCommand(owner, true))
        val campaign =
            jdbc.queryForObject(
                "INSERT INTO matched_bid_email_campaigns(delivery_date,window_start,window_end,prepared_at,account_id_upper_bound) VALUES (?,?,?,?,?) RETURNING id",
                Long::class.java,
                window.deliveryDate,
                window.start.atOffset(ZoneOffset.UTC),
                window.end.atOffset(ZoneOffset.UTC),
                now,
                owner,
            )!!
        val job =
            jdbc.queryForObject(
                "INSERT INTO account_matched_bid_email_jobs(campaign_id,account_id,status,filter_snapshot,recommendation_queried_at,created_at,updated_at) VALUES (?,?,'READY','{\"schemaVersion\":1}',?,?,?) RETURNING id",
                Long::class.java,
                campaign,
                owner,
                now,
                now,
                now,
            )!!
        addCard(job, "저장된 공고")
        return stages.claim(limits(), emptySet())!!
    }

    private fun addCard(
        job: Long,
        title: String,
    ): Long {
        val id =
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES (?,'0','현재 제목','CONSTRUCTION','NORMAL') RETURNING id",
                Long::class.java,
                UUID.randomUUID().toString().take(20),
            )!!
        jdbc.update(
            "INSERT INTO bid_notice_user_publications(bid_notice_id,published_at,first_available_at) VALUES (?,?,?)",
            id,
            window.start.atOffset(ZoneOffset.UTC),
            window.start.atOffset(ZoneOffset.UTC),
        )
        jdbc.update(
            "INSERT INTO account_matched_bid_email_items(job_id,bid_notice_id,notice_snapshot) VALUES (?,?,?::jsonb)",
            job,
            id,
            serializer.writeCard(
                MatchedBidEmailCard(id, title, BidType.CONSTRUCTION, null, null, null, listOf(MatchedBidEmailClassification(null, null))),
            ),
        )
        return id
    }

    private fun limits() =
        MatchedBidEmailDeliveryLimits(
            10,
            10,
            clock.instant().plusSeconds(30),
            MatchedBidEmailDatabaseLimits(Duration.ofSeconds(6), Duration.ofSeconds(4)),
            Duration.ofSeconds(60),
            Duration.ofMinutes(2),
            MatchedBidEmailOrigin("https://example.com"),
            Email.of("sender@example.com"),
            5242880,
        )

    private fun status(job: Long) =
        jdbc.queryForObject("SELECT status FROM account_matched_bid_email_jobs WHERE id=?", String::class.java, job)

    private fun attempts(job: Long) =
        jdbc.queryForObject("SELECT count(*) FROM matched_bid_email_attempts WHERE job_id=?", Long::class.java, job)

    @TestConfiguration
    class Configuration {
        @Bean @Primary
        fun recipientClock() = MutableClock()

        @Bean @Primary
        fun recipientMail() = RecordingMail()
    }

    class MutableClock : Clock() {
        val now = AtomicReference(Instant.EPOCH)

        override fun instant(): Instant = now.get()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }

    class RecordingMail : MatchedBidEmailMailPort {
        val calls = mutableListOf<MatchedBidEmailPayload>()
        var inspect: () -> Unit = {}

        override fun send(
            payload: MatchedBidEmailPayload,
            maxMimeBytes: Long,
        ): MatchedBidEmailMailResult {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()
            inspect()
            calls.add(payload)
            return MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.ACCEPTED)
        }
    }
}
