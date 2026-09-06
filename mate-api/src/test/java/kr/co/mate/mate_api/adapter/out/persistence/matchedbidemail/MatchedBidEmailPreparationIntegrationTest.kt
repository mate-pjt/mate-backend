package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticePublicationChecklistSeed
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationStore
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterResult
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterSource
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailPreparationLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.PrepareMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceKind
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationFact
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationOutcome
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType
import kr.co.mate.mate_api.application.port.out.matchedbidemail.EnumerateMatchedBidEmailAccountsCommand
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCampaignPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPreparationPort
import kr.co.mate.mate_api.application.service.matchedbidemail.MatchedBidEmailAccountPreparationService
import kr.co.mate.mate_api.application.service.matchedbidemail.MatchedBidEmailCampaignService
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, MatchedBidEmailPreparationIntegrationTest.ClockConfiguration::class)
class MatchedBidEmailPreparationIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transaction: TransactionTemplate

    @Autowired private lateinit var campaigns: MatchedBidEmailCampaignPort

    @Autowired private lateinit var jobs: MatchedBidEmailPreparationPort

    @Autowired private lateinit var campaignService: MatchedBidEmailCampaignService

    @Autowired private lateinit var accountService: MatchedBidEmailAccountPreparationService

    @Autowired private lateinit var preparation: PrepareMatchedBidEmailUseCase

    @Autowired private lateinit var writer: BidNoticeUserPublicationStore

    @Autowired private lateinit var serializer: MatchedBidEmailSnapshotSerializer

    @Autowired private lateinit var clock: MutableClock

    @MockitoBean private lateinit var filters: PersonalBidNoticeFilterUseCase

    private val window = MatchedBidEmailWindow(LocalDate.parse("2026-09-06"))
    private val dbLimits = MatchedBidEmailDatabaseLimits(Duration.ofSeconds(2), Duration.ofMillis(150))
    private val emptyFilter =
        PersonalBidNoticeFilterResult(PersonalBidNoticeFilterSource.EMPTY_DEFAULT, null, false, PersonalBidNoticeFilter.empty())

    @BeforeEach
    fun setUp() {
        // 이 class 전용 Spring context가 발급한 격리 DB의 fixture만 비운다.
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
        clock.set(window.end.plusSeconds(1800))
        `when`(filters.get(anyLong())).thenReturn(emptyFilter)
    }

    @Test
    fun `회차는 최초 번호 공개와 종료 전 대표만 고정하고 새 계정 상한과 후속 정정으로 바뀌지 않는다`() {
        val original = notice("fresh", "000", window.start)
        val correction = notice("fresh", "001", window.end.minusSeconds(1))
        notice("fresh", "002", window.end.plusSeconds(300))
        notice("old", "000", window.start.minusSeconds(1))
        notice("old", "001", window.start.plusSeconds(60))
        val rebid = notice("new-number", "000", window.end.minusSeconds(60))
        notice("edge", "000", window.end)
        val owner = account()
        val campaign = requireNotNull(campaignService.create(window, campaigns.accountUpperBound(dbLimits), dbLimits))
        assertThat(candidateIds(campaign.id)).containsExactlyInAnyOrder(correction, rebid).doesNotContain(original)
        val laterAccount = account()
        notice("later", "000", window.end.plusSeconds(300))
        val replay = requireNotNull(campaignService.create(window, laterAccount, dbLimits))
        assertThat(replay).isEqualTo(campaign)
        assertThat(replay.accountUpperBound).isEqualTo(owner)
        assertThat(candidateIds(campaign.id)).containsExactlyInAnyOrder(correction, rebid)
        clock.set(window.expiresAt)
        assertThat(campaignService.create(window, laterAccount, dbLimits)).isNull()
    }

    @Test
    fun `대표는 숫자 차수로 비교하고 동등한 선행 0과 비숫자 값도 안전하게 처리한다`() {
        notice("numeric", "2", window.start)
        val ten = notice("numeric", "10", window.start.plusSeconds(1))
        notice("numeric", "XYZ", window.start.plusSeconds(2))
        val newerSource = notice("zeroes", "02", window.start)
        val laterId = notice("zeroes", "2", window.start.plusSeconds(1))
        jdbc.update("UPDATE bid_notices SET notice_published_at=? WHERE id=?", window.start.atOffset(ZoneOffset.UTC), newerSource)
        jdbc.update(
            "UPDATE bid_notices SET notice_published_at=? WHERE id=?",
            window.start.minusSeconds(1).atOffset(ZoneOffset.UTC),
            laterId,
        )
        notice("equal", "002", window.start)
        val deterministic = notice("equal", "2", window.start)
        notice("unknown", "A", window.start)
        notice("unknown", "-1", window.start)
        val large = notice("large", "9999999999", window.start)
        val campaign = requireNotNull(campaignService.create(window, campaigns.accountUpperBound(dbLimits), dbLimits))
        assertThat(candidateIds(campaign.id)).containsExactlyInAnyOrder(ten, newerSource, deterministic, large)
        assertThat(jdbc.queryForObject("SELECT bid_ntce_ord FROM bid_notices WHERE id=?", String::class.java, newerSource)).isEqualTo("02")
    }

    @Test
    fun `PENDING 생성과 cursor는 같이 rollback하고 정상 생성 위치만 전진한다`() {
        val owner = account()
        val campaign = requireNotNull(campaignService.create(window, owner, dbLimits))
        assertThrows<IllegalStateException> {
            transaction.executeWithoutResult {
                val locked = requireNotNull(campaigns.lockForEnumeration(campaign.id, dbLimits))
                campaigns.createPendingAndAdvance(EnumerateMatchedBidEmailAccountsCommand(locked, listOf(owner), true, clock.instant()))
                error("격리 rollback 검증")
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_matched_bid_email_jobs", Long::class.java)).isZero()
        assertThat(campaigns.find(window, dbLimits)?.accountCursor).isZero()
        campaignService.enumerate(campaign.id, 10, dbLimits)
        campaignService.enumerate(campaign.id, 10, dbLimits)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_matched_bid_email_jobs", Long::class.java)).isEqualTo(1)
        assertThat(campaigns.find(window, dbLimits)?.enumerationCompleted).isTrue()
    }

    @Test
    fun `준비 실패 계정은 PENDING에 남고 다음 계정은 READY가 되며 복구는 저장한 작업으로 진행한다`() {
        val bad = account()
        val good = account()
        val ids = (1..3).map { notice("candidate$it", "000", window.end.minusSeconds(60)) }
        `when`(filters.get(bad)).thenThrow(IllegalStateException("private-fixture-do-not-record"))
        val first = preparation.prepare(limits(chunkSize = 1))
        assertThat(first.prepared).isEqualTo(1)
        assertThat(first.failed).isEqualTo(1)
        assertThat(status(bad)).isEqualTo("PENDING")
        assertThat(status(good)).isEqualTo("READY")
        val badJob = jobId(bad)
        assertThat(
            jdbc.queryForObject("SELECT error_kind FROM account_matched_bid_email_jobs WHERE id=?", String::class.java, badJob),
        ).isEqualTo("PREPARATION_FAILED")
        assertThat(
            jdbc.queryForObject("SELECT attempt_count FROM account_matched_bid_email_jobs WHERE id=?", Int::class.java, badJob),
        ).isZero()
        assertThat(jobs.nextPending(requireNotNull(first.campaignId), clock.instant().minusSeconds(30), emptySet(), dbLimits)).isNull()
        assertThat(
            jdbc.queryForList("SELECT bid_notice_id FROM account_matched_bid_email_items WHERE job_id=?", Long::class.java, jobId(good)),
        ).containsExactlyInAnyOrderElementsOf(ids)
        assertThat(preparation.prepare(limits()).failed).isZero()

        clock.set(clock.instant().plusSeconds(30))
        doReturn(emptyFilter).`when`(filters).get(bad)
        assertThat(preparation.prepare(limits()).prepared).isEqualTo(1)
        assertThat(status(bad)).isEqualTo("READY")
        // READY 뒤 조건과 제목이 바뀌어도 이미 저장한 추천을 다시 계산하지 않는다.
        jdbc.update("UPDATE bid_notices SET notice_name='후속 변경' WHERE id=?", ids.first())
        val changed = emptyFilter.copy(filter = PersonalBidNoticeFilter(bidTypes = setOf(BidType.SERVICE)))
        `when`(filters.get(good)).thenReturn(changed)
        assertThat(accountService.prepare(jobId(good), limits())).isFalse()
        val stored =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT notice_snapshot::text FROM account_matched_bid_email_items WHERE job_id=? AND bid_notice_id=?",
                    String::class.java,
                    jobId(good),
                    ids.first(),
                ),
            )
        assertThat(serializer.readCard(stored).noticeName).isEqualTo("격리 공고")
    }

    @Test
    fun `OFF 비활성 삭제는 준비에서 제외하고 빈 추천과 만료는 terminal 상태로 남긴다`() {
        val off = account()
        val suspended = account()
        val deleted = account()
        val empty = account()
        val expired = account()
        val campaign = requireNotNull(campaignService.create(window, expired, dbLimits))
        campaignService.enumerate(campaign.id, 10, dbLimits)
        jdbc.update("UPDATE account_matched_bid_email_settings SET enabled=false WHERE account_id=?", off)
        jdbc.update("UPDATE accounts SET status='SUSPENDED' WHERE id=?", suspended)
        jdbc.update("UPDATE accounts SET deleted_at=CURRENT_TIMESTAMP WHERE id=?", deleted)
        listOf(off, suspended, deleted, empty).forEach { accountService.prepare(jobId(it), limits()) }
        assertThat(listOf(status(off), status(suspended), status(deleted))).containsOnly("INELIGIBLE")
        assertThat(status(empty)).isEqualTo("SKIPPED_EMPTY")
        clock.set(window.expiresAt)
        accountService.prepare(jobId(expired), limits())
        assertThat(status(expired)).isEqualTo("EXPIRED")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_matched_bid_email_items", Long::class.java)).isZero()
    }

    @Test
    fun `독립 실패 기록과 잠금 밖 조회는 각자 timeout을 적용하고 한도를 connection에 남기지 않는다`() {
        val owner = account()
        val campaign = requireNotNull(campaignService.create(window, owner, dbLimits))
        campaignService.enumerate(campaign.id, 10, dbLimits)
        val job = jobId(owner)
        whileLocked("SELECT id FROM account_matched_bid_email_jobs WHERE id=$job FOR UPDATE") {
            assertThrows<Exception> { accountService.recordFailure(job, dbLimits) }
        }
        assertThat(status(owner)).isEqualTo("PENDING")
        assertThat(accountService.recordFailure(job, dbLimits)).isTrue()
        whileLocked("LOCK TABLE accounts IN ACCESS EXCLUSIVE MODE") {
            assertThrows<Exception> { campaigns.accountUpperBound(dbLimits) }
        }
        whileLocked("LOCK TABLE matched_bid_email_campaigns IN ACCESS EXCLUSIVE MODE") {
            assertThrows<Exception> { campaigns.find(window, dbLimits) }
        }
        whileLocked("LOCK TABLE account_matched_bid_email_jobs IN ACCESS EXCLUSIVE MODE") {
            assertThrows<Exception> { jobs.nextPending(campaign.id, clock.instant(), emptySet(), dbLimits) }
        }
        assertThat(jdbc.queryForObject("SHOW lock_timeout", String::class.java)).isNotEqualTo("150ms")
    }

    @Test
    fun `공개 SHARE를 기다린 writer는 잠금 뒤 시각을 사용하며 지연 시도와 replay로 소급하지 않는다`() {
        val id = notice("writer", "000", null)
        val run =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end,status,started_at,completed_at) VALUES (?,'INCREMENTAL',?,?,'COMPLETED',?,?) RETURNING id",
                    Long::class.java,
                    UUID.randomUUID().toString(),
                    window.start.atOffset(ZoneOffset.UTC),
                    window.end.atOffset(ZoneOffset.UTC),
                    window.start.atOffset(ZoneOffset.UTC),
                    window.end.atOffset(ZoneOffset.UTC),
                ),
            )
        val facts =
            listOf(
                BidNoticeUserPublicationRequirementType.LICENSE_LIMIT,
                BidNoticeUserPublicationRequirementType.PARTICIPATION_REGION,
                BidNoticeUserPublicationRequirementType.BASE_AMOUNT,
            ).map {
                BidNoticeUserPublicationFact(
                    id,
                    it,
                    BidNoticeUserPublicationOutcome.FAILED,
                    if (it ==
                        BidNoticeUserPublicationRequirementType.BASE_AMOUNT
                    ) {
                        BidNoticeUserPublicationEvidenceKind.BASE_AMOUNT_TARGET
                    } else {
                        BidNoticeUserPublicationEvidenceKind.ENRICHMENT_STATUS
                    },
                    run,
                    window.start.minusSeconds(60).atOffset(ZoneOffset.UTC),
                )
            }
        transaction.executeWithoutResult {
            writer.ensureRequirements(
                listOf(BidNoticePublicationChecklistSeed(id, BidType.CONSTRUCTION, clock.instant().atOffset(ZoneOffset.UTC))),
            )
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            var pending: java.util.concurrent.Future<*>? = null
            whileLocked("LOCK TABLE bid_notice_user_publications IN SHARE MODE") {
                clock.set(window.end.minusSeconds(1))
                pending = executor.submit { transaction.executeWithoutResult { writer.project(facts) } }
                // writer의 실제 잠금 대기를 관찰한 뒤 시계를 경계 뒤로 옮긴다. 고정 sleep으로 실행 순서를 추측하지 않는다.
                val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                var waiting = false
                while (!waiting && System.nanoTime() < until) {
                    waiting =
                        jdbc.queryForObject(
                            "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE relation='bid_notice_user_publications'::regclass AND mode='RowExclusiveLock' AND NOT granted)",
                            Boolean::class.java,
                        ) ==
                        true
                    Thread.yield()
                }
                assertThat(waiting).isTrue()
                clock.set(window.end.plusSeconds(300))
            }
            requireNotNull(pending).get(5, TimeUnit.SECONDS)
            val first =
                jdbc.queryForObject(
                    "SELECT first_available_at FROM bid_notice_user_publications WHERE bid_notice_id=?",
                    OffsetDateTime::class.java,
                    id,
                )
            assertThat(first?.toInstant()).isEqualTo(window.end.plusSeconds(300))
            assertThat(
                jdbc
                    .queryForObject(
                        "SELECT published_at FROM bid_notice_user_publications WHERE bid_notice_id=?",
                        OffsetDateTime::class.java,
                        id,
                    )?.toInstant(),
            ).isEqualTo(window.start.minusSeconds(60))
            clock.set(window.end.plusSeconds(600))
            transaction.executeWithoutResult { writer.project(facts) }
            assertThat(
                jdbc.queryForObject(
                    "SELECT first_available_at FROM bid_notice_user_publications WHERE bid_notice_id=?",
                    OffsetDateTime::class.java,
                    id,
                ),
            ).isEqualTo(first)
        } finally {
            executor.shutdownNow()
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun create_writerAlreadyInserted_waitsForCommitOrRollback(rollback: Boolean) {
        val id = notice("commit-edge", "000", null)
        val facts = publicationFacts(id, window.end.minusSeconds(600))
        val inserted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        clock.set(window.end.minusNanos(1000))
        val writerFuture =
            executor.submit {
                transaction.executeWithoutResult { status ->
                    writer.project(facts)
                    inserted.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                    if (rollback) status.setRollbackOnly()
                }
            }
        try {
            check(inserted.await(5, TimeUnit.SECONDS))
            clock.set(window.end)
            val copy =
                executor.submit<kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCampaign?> {
                    campaignService.create(window, 0, MatchedBidEmailDatabaseLimits(Duration.ofSeconds(5), Duration.ofSeconds(3)))
                }
            awaitPublicationWait("ShareLock")
            assertThat(copy.isDone).isFalse()
            // 독립 SELECT는 writer의 미commit 행을 보지 않으며 테이블 잠금 대기에 막히지 않는다.
            assertThat(
                jdbc.queryForObject("SELECT count(*) FROM bid_notice_user_publications WHERE bid_notice_id=?", Long::class.java, id),
            ).isZero()
            assertThat(jdbc.queryForObject("SELECT count(*) FROM matched_bid_email_campaigns", Long::class.java)).isZero()
            release.countDown()
            writerFuture.get(5, TimeUnit.SECONDS)
            val campaign = requireNotNull(copy.get(5, TimeUnit.SECONDS))
            assertThat(candidateIds(campaign.id)).isEqualTo(if (rollback) emptySet<Long>() else setOf(id))
        } finally {
            release.countDown()
            try {
                writerFuture.get(5, TimeUnit.SECONDS)
            } finally {
                executor.shutdownNow()
                assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()
            }
        }
    }

    @Test
    fun create_publicationLockTimeout_rollsBackWholeCampaignAndCanRetry() {
        val id = notice("timeout-edge", "000", window.end.minusNanos(1000))
        whileLocked("LOCK TABLE bid_notice_user_publications IN ROW EXCLUSIVE MODE") {
            val failure = assertThrows<Exception> { campaignService.create(window, 0, dbLimits) }
            val causes = generateSequence<Throwable>(failure) { it.cause }.toList()
            assertThat(causes.filterIsInstance<java.sql.SQLException>().map { it.sqlState }).contains("55P03")
            assertThat(jdbc.queryForObject("SELECT count(*) FROM matched_bid_email_campaigns", Long::class.java)).isZero()
            assertThat(jdbc.queryForObject("SELECT count(*) FROM matched_bid_email_campaign_notices", Long::class.java)).isZero()
        }
        assertThat(candidateIds(requireNotNull(campaignService.create(window, 0, dbLimits)).id)).containsExactly(id)
    }

    @Test
    fun prepare_latePublicWriterRecord_isOnlyInNextWindowAndReplayPreservesBothTimes() {
        val id = notice("late-evidence", "000", null)
        val evidence = window.end.minusSeconds(600)
        jdbc.update("UPDATE bid_notices SET notice_published_at=? WHERE id=?", evidence.atOffset(ZoneOffset.UTC), id)
        val facts = publicationFacts(id, evidence)
        clock.set(window.end.plusSeconds(300))
        transaction.executeWithoutResult { writer.project(facts) }
        val before = jdbc.queryForMap("SELECT published_at,first_available_at FROM bid_notice_user_publications WHERE bid_notice_id=?", id)
        assertThat((before["published_at"] as java.sql.Timestamp).toInstant()).isEqualTo(evidence)
        assertThat((before["first_available_at"] as java.sql.Timestamp).toInstant()).isEqualTo(window.end.plusSeconds(300))
        clock.set(window.end.plusSeconds(1800))
        assertThat(candidateIds(requireNotNull(campaignService.create(window, 0, dbLimits)).id)).isEmpty()
        transaction.executeWithoutResult { writer.project(facts) }
        assertThat(
            jdbc.queryForMap("SELECT published_at,first_available_at FROM bid_notice_user_publications WHERE bid_notice_id=?", id),
        ).isEqualTo(before)
        clock.set(window.expiresAt)
        val next = MatchedBidEmailWindow(window.deliveryDate.plusDays(1))
        assertThat(candidateIds(requireNotNull(campaignService.create(next, 0, dbLimits)).id)).containsExactly(id)
    }

    private fun publicationFacts(
        id: Long,
        at: Instant,
    ): List<BidNoticeUserPublicationFact> {
        val run =
            jdbc.queryForObject(
                "INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end,status,started_at,completed_at) VALUES (?,'INCREMENTAL',?,?,'COMPLETED',?,?) RETURNING id",
                Long::class.java,
                UUID.randomUUID().toString(),
                window.start.atOffset(ZoneOffset.UTC),
                window.end.atOffset(ZoneOffset.UTC),
                window.start.atOffset(ZoneOffset.UTC),
                window.end.atOffset(ZoneOffset.UTC),
            )!!
        transaction.executeWithoutResult {
            writer.ensureRequirements(listOf(BidNoticePublicationChecklistSeed(id, BidType.CONSTRUCTION, at.atOffset(ZoneOffset.UTC))))
        }
        return listOf(
            BidNoticeUserPublicationRequirementType.LICENSE_LIMIT,
            BidNoticeUserPublicationRequirementType.PARTICIPATION_REGION,
            BidNoticeUserPublicationRequirementType.BASE_AMOUNT,
        ).map {
            BidNoticeUserPublicationFact(
                id,
                it,
                BidNoticeUserPublicationOutcome.FAILED,
                if (it == BidNoticeUserPublicationRequirementType.BASE_AMOUNT) {
                    BidNoticeUserPublicationEvidenceKind.BASE_AMOUNT_TARGET
                } else {
                    BidNoticeUserPublicationEvidenceKind.ENRICHMENT_STATUS
                },
                run,
                at.atOffset(ZoneOffset.UTC),
            )
        }
    }

    private fun awaitPublicationWait(mode: String) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        do {
            if (jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE relation='bid_notice_user_publications'::regclass AND mode=? AND NOT granted)",
                    Boolean::class.java,
                    mode,
                ) == true
            ) {
                return
            }
            Thread.yield()
        } while (System.nanoTime() < until)
        error("Expected publication lock wait was not observed")
    }

    private fun limits(chunkSize: Int = 10) = MatchedBidEmailPreparationLimits(10, 10, chunkSize, clock.instant().plusSeconds(30), dbLimits)

    private fun candidateIds(campaignId: Long): Set<Long> =
        requireNotNull(transaction.execute { campaigns.candidateIds(campaignId, 0, 100) })

    private fun jobId(owner: Long): Long =
        requireNotNull(jdbc.queryForObject("SELECT id FROM account_matched_bid_email_jobs WHERE account_id=?", Long::class.java, owner))

    private fun status(owner: Long): String? =
        jdbc.queryForObject("SELECT status FROM account_matched_bid_email_jobs WHERE account_id=?", String::class.java, owner)

    private fun account(): Long {
        val id =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                    Long::class.java,
                    "${UUID.randomUUID()}@example.com",
                ),
            )
        jdbc.update(
            "INSERT INTO account_matched_bid_email_settings(account_id,enabled,created_at,updated_at) VALUES (?,true,?,?)",
            id,
            clock.instant().atOffset(ZoneOffset.UTC),
            clock.instant().atOffset(ZoneOffset.UTC),
        )
        return id
    }

    private fun notice(
        number: String,
        order: String,
        published: Instant?,
    ): Long {
        val id =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,bid_end_date) VALUES (?,?,'격리 공고','CONSTRUCTION','NORMAL',?) RETURNING id",
                    Long::class.java,
                    number,
                    order,
                    window.expiresAt.plusSeconds(3600).atOffset(ZoneOffset.UTC),
                ),
            )
        if (published !=
            null
        ) {
            jdbc.update(
                "INSERT INTO bid_notice_user_publications(bid_notice_id,published_at,first_available_at) VALUES (?,?,?)",
                id,
                published.atOffset(ZoneOffset.UTC),
                published.atOffset(ZoneOffset.UTC),
            )
        }
        return id
    }

    @Test
    @Timeout(20)
    fun whileLocked_holderSqlFailure_terminatesOwnedExecutorBeforeReturning() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val failure =
                assertThrows<ExecutionException> {
                    whileLocked("SELECT 1 / 0", executor) {
                        error("실패한 holder는 action을 실행하면 안 된다")
                    }
                }
            assertThat(
                generateSequence<Throwable>(failure) { it.cause }.filterIsInstance<java.sql.SQLException>().map { it.sqlState }.toList(),
            ).contains("22012")
            // 회귀 자체의 안전 정리 전에 helper가 소유 executor를 종료했는지 관찰한다.
            assertThat(executor.isShutdown).isTrue()
            assertThat(executor.isTerminated).isTrue()
        } finally {
            // 누수가 재발해 assertion이 실패해도 test worker에 실행기를 남기지 않는다.
            executor.shutdownNow()
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()
        }
    }

    /** 전달받은 executor도 이 helper가 소유하며, holder 실패를 전파하기 전에 종료하고 최대5초 기다린다. */
    private fun whileLocked(
        sql: String,
        executor: ExecutorService = Executors.newSingleThreadExecutor(),
        action: () -> Unit,
    ) {
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder =
            executor.submit {
                transaction.executeWithoutResult {
                    jdbc.execute(sql)
                    locked.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }
        try {
            check(locked.await(5, TimeUnit.SECONDS))
            action()
        } finally {
            release.countDown()
            try {
                holder.get(5, TimeUnit.SECONDS)
            } finally {
                executor.shutdownNow()
                assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()
            }
        }
    }

    @TestConfiguration
    class ClockConfiguration {
        @Bean @Primary
        fun emailPreparationClock(): MutableClock = MutableClock()
    }

    class MutableClock : Clock() {
        private val current = AtomicReference(Instant.EPOCH)

        fun set(value: Instant) {
            current.set(value)
        }

        override fun instant(): Instant = current.get()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }
}
