package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticePersistenceAdapter
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationProjectionPersistenceAdapter
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationStore
import kr.co.mate.mate_api.adapter.out.persistence.bidnoticealert.AccountBidNoticeAlertLifecyclePersistenceAdapter
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventCommitCommand
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventRecord
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventType
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceKind
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationFact
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationOutcome
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType
import kr.co.mate.mate_api.application.port.out.bidnoticealert.DisableAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.SaveAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeAlertEventDispatchService
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeAlertEventRecordingService
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Testcontainers
class BidNoticeAlertEventDispatchPersistenceAdapterTest {
    private lateinit var jdbc: JdbcTemplate
    private lateinit var transaction: TransactionTemplate
    private lateinit var service: BidNoticeAlertEventDispatchService
    private lateinit var recordingAdapter: BidNoticeAlertEventRecordingPersistenceAdapter
    private lateinit var recordingService: BidNoticeAlertEventRecordingService
    private lateinit var bidNoticePersistencePort: BidNoticePersistencePort
    private lateinit var publicationAdapter: BidNoticeUserPublicationProjectionPersistenceAdapter
    private lateinit var alertLifecycleAdapter: AccountBidNoticeAlertLifecyclePersistenceAdapter

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase()
        val postgres = server.container
        val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
        transaction = TransactionTemplate(DataSourceTransactionManager(dataSource))
        val dsl = DSL.using(TransactionAwareDataSourceProxy(dataSource), SQLDialect.POSTGRES)
        service =
            BidNoticeAlertEventDispatchService(
                BidNoticeAlertEventDispatchPersistenceAdapter(dsl),
                Clock.fixed(DISPATCHED_AT.toInstant(), ZoneOffset.UTC),
            )
        recordingAdapter = BidNoticeAlertEventRecordingPersistenceAdapter(dsl, BidNoticeAlertEventPersistenceWriter(dsl))
        recordingService = BidNoticeAlertEventRecordingService(recordingAdapter, service)
        val publicationStore = BidNoticeUserPublicationStore(dsl, Clock.fixed(DETECTED_AT.toInstant(), ZoneOffset.UTC))
        bidNoticePersistencePort = BidNoticePersistenceAdapter(dsl, Clock.fixed(DETECTED_AT.toInstant(), ZoneOffset.UTC), publicationStore)
        publicationAdapter = BidNoticeUserPublicationProjectionPersistenceAdapter(publicationStore)
        alertLifecycleAdapter = AccountBidNoticeAlertLifecyclePersistenceAdapter(dsl)
    }

    @Test
    fun `기존 재공고와 이전 공고 동시 갱신은 내부 ID 순서로 직렬화해 한 번만 연결하고 알린다`() {
        val targetId =
            insertNotice(
                number = "EXISTING-RACE-TARGET",
                order = "002",
                publishedAt = DETECTED_AT.minusHours(1),
                isReannouncement = true,
                previousNo = "EXISTING-RACE-PREV",
            )
        val previousId = insertNotice("EXISTING-RACE-PREV", publishedAt = DETECTED_AT.minusHours(2))
        assertThat(targetId).isLessThan(previousId)
        insertPublication(targetId)
        val accountId = insertAccount("existing-race@example.com")
        insertAlert(accountId, previousId, DETECTED_AT.minusMinutes(30))
        val targetCommand =
            collectedNoticeCommand(
                number = "EXISTING-RACE-TARGET",
                order = "002",
                sourceVersionAt = DETECTED_AT.minusMinutes(10),
                publishedAt = DETECTED_AT.minusHours(1),
                reannouncement = false,
                previousNo = null,
            )
        val previousCommand =
            collectedNoticeCommand(
                number = "EXISTING-RACE-PREV",
                sourceVersionAt = DETECTED_AT.minusMinutes(9),
                publishedAt = DETECTED_AT.minusHours(2),
            )

        runConcurrentNoticeCollections(targetCommand, previousCommand)
        collectNoticeInProductionOrder(targetCommand, DETECTED_AT.plusMinutes(1))
        collectNoticeInProductionOrder(previousCommand, DETECTED_AT.plusMinutes(1))

        assertThat(previousNoticeId(targetId)).isEqualTo(previousId)
        assertThat(reannouncementEventCount(targetId)).isEqualTo(1)
        assertThat(notificationCount()).isEqualTo(1)
        assertThat(notification(accountId)).containsEntry("type", "BID_NOTICE_REANNOUNCED")
    }

    @Test
    fun `신규 재공고와 이전 공고 동시 수집은 번호 gate 아래에서 한 번만 연결하고 이후 등록자에게 소급하지 않는다`() {
        val targetCommand =
            collectedNoticeCommand(
                number = "NEW-RACE-TARGET",
                sourceVersionAt = DETECTED_AT.minusMinutes(10),
                publishedAt = DETECTED_AT.minusHours(1),
                reannouncement = true,
                previousNo = "NEW-RACE-PREVIOUS",
            )
        val previousCommand =
            collectedNoticeCommand(
                number = "NEW-RACE-PREVIOUS",
                sourceVersionAt = DETECTED_AT.minusMinutes(9),
                publishedAt = DETECTED_AT.minusHours(2),
            )

        runConcurrentNoticeCollections(targetCommand, previousCommand)
        val targetId = noticeId("NEW-RACE-TARGET")
        val previousId = noticeId("NEW-RACE-PREVIOUS")
        insertPublication(targetId)
        val lateAccountId = insertAccount("new-race-late@example.com")
        transaction.executeWithoutResult {
            alertLifecycleAdapter.activate(
                SaveAccountBidNoticeAlertCommand(lateAccountId, previousId, DETECTED_AT.plusMinutes(5)),
            )
            service.dispatchPublishedNotices(setOf(targetId))
        }
        collectNoticeInProductionOrder(targetCommand, DETECTED_AT.plusMinutes(10))
        collectNoticeInProductionOrder(previousCommand, DETECTED_AT.plusMinutes(10))

        assertThat(previousNoticeId(targetId)).isEqualTo(previousId)
        assertThat(reannouncementEventCount(targetId)).isEqualTo(1)
        assertThat(notificationCount()).isZero()
        assertThat(dispatchedReannouncementEventCount(targetId)).isEqualTo(1)
    }

    @Test
    fun `같은 공고번호의 신규 차수들이 동시에 수집돼도 이전 숫자 차수를 한 번만 연결한다`() {
        val targetCommand =
            collectedNoticeCommand(
                number = "SAME-RACE",
                order = "002",
                sourceVersionAt = DETECTED_AT.minusMinutes(10),
                publishedAt = DETECTED_AT.minusHours(1),
                reannouncement = true,
                previousNo = null,
            )
        val previousCommand =
            collectedNoticeCommand(
                number = "SAME-RACE",
                order = "001",
                sourceVersionAt = DETECTED_AT.minusMinutes(9),
                publishedAt = DETECTED_AT.minusHours(2),
            )

        runConcurrentNoticeCollections(targetCommand, previousCommand)
        collectNoticeInProductionOrder(targetCommand, DETECTED_AT.plusMinutes(1))
        collectNoticeInProductionOrder(previousCommand, DETECTED_AT.plusMinutes(1))

        val targetId = noticeId("SAME-RACE", "002")
        val previousId = noticeId("SAME-RACE", "001")
        assertThat(previousNoticeId(targetId)).isEqualTo(previousId)
        assertThat(reannouncementEventCount(targetId)).isEqualTo(1)
        assertThat(notificationCount()).isZero()
    }

    @Test
    fun `비공개 사건은 보류하고 공개 직후 등록 계정에 전달한다`() {
        val noticeId = insertNotice("PENDING")
        val accountId = insertAccount("pending@example.com")
        insertAlert(accountId, noticeId, DETECTED_AT)
        val eventId = insertEvent("CORRECTED", noticeId, noticeId, "corrected:$noticeId")

        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }
        assertThat(notificationCount()).isZero()
        assertThat(dispatchedAt(eventId)).isNull()

        insertPublication(noticeId)
        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }

        assertThat(notificationCount()).isEqualTo(1)
        assertThat(dispatchedAt(eventId)).isEqualTo(DISPATCHED_AT)
        val notification = notification(accountId)
        assertThat(notification)
            .containsEntry("type", "BID_NOTICE_CORRECTED")
            .containsEntry("title_snapshot", "제목 CORRECTED")
            .containsEntry("body_snapshot", "본문 CORRECTED")
            .containsEntry("action_path_snapshot", "/bid-notices/$noticeId")
        assertThat((notification["created_at"] as java.sql.Timestamp).toInstant()).isEqualTo(DISPATCHED_AT.toInstant())
    }

    @ParameterizedTest
    @ValueSource(strings = ["CORRECTED", "CANCELLED", "REANNOUNCED", "RESULT_COMPLETED"])
    fun `상세 알림 OFF 계정은 제외하고 다른 구독자는 사건을 받는다`(type: String) {
        val noticeId = insertNotice("DETAIL-SETTING")
        val targetId = if (type == "REANNOUNCED") insertNotice("DETAIL-REANNOUNCED") else noticeId
        insertPublication(targetId)
        val enabled = insertAccount("detail-on@example.com")
        val disabled = insertAccount("detail-off@example.com")
        insertAlert(enabled, noticeId, DETECTED_AT.minusMinutes(1))
        insertAlert(disabled, noticeId, DETECTED_AT.minusMinutes(1))
        jdbc.update("INSERT INTO account_notification_settings(account_id, detail_alerts_enabled) VALUES (?, false)", disabled)
        val eventId =
            insertEvent(
                type,
                noticeId,
                targetId,
                "setting:$noticeId",
                resultId =
                    if (type == "RESULT_COMPLETED") {
                        insertResult(noticeId)
                    } else {
                        null
                    },
            )
        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(targetId)) }
        assertThat(notificationCount()).isEqualTo(1)
        assertThat(notification(enabled)).containsEntry("type", "BID_NOTICE_$type")
        assertThat(dispatchedAt(eventId)).isEqualTo(DISPATCHED_AT)
    }

    @Test
    fun `등록과 계정 상태는 사건 발견 시각과 현재 활성 상태를 모두 만족해야 한다`() {
        val noticeId = insertNotice("ELIGIBILITY")
        insertPublication(noticeId)
        val equal = insertAccount("equal@example.com")
        val later = insertAccount("later@example.com")
        val disabled = insertAccount("disabled@example.com")
        val suspended = insertAccount("suspended@example.com", "SUSPENDED")
        val withdrawn = insertAccount("withdrawn@example.com", "WITHDRAWN")
        val deleted = insertAccount("deleted@example.com", deleted = true)
        insertAlert(equal, noticeId, DETECTED_AT)
        insertAlert(later, noticeId, DETECTED_AT.plusNanos(1_000))
        insertAlert(disabled, noticeId, DETECTED_AT.minusMinutes(1), DETECTED_AT.plusMinutes(1))
        insertAlert(suspended, noticeId, DETECTED_AT.minusMinutes(1))
        insertAlert(withdrawn, noticeId, DETECTED_AT.minusMinutes(1))
        insertAlert(deleted, noticeId, DETECTED_AT.minusMinutes(1))
        val eventId = insertEvent("RESULT_COMPLETED", noticeId, noticeId, "result:$noticeId", resultId = insertResult(noticeId))

        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }

        assertThat(notificationAccountIds()).containsExactly(equal)
        assertThat(dispatchedAt(eventId)).isEqualTo(DISPATCHED_AT)
    }

    @Test
    fun `보류 사건 뒤 해제하고 재등록하면 과거 사건은 제외하고 이후 사건만 전달한다`() {
        val noticeId = insertNotice("REACTIVATED")
        val accountId = insertAccount("reactivated@example.com")
        insertAlert(accountId, noticeId, DETECTED_AT.minusMinutes(1))
        val pastEventId = insertEvent("CORRECTED", noticeId, noticeId, "past:$noticeId")

        transaction.executeWithoutResult {
            alertLifecycleAdapter.deactivate(
                DisableAccountBidNoticeAlertCommand(accountId, noticeId, DETECTED_AT.plusMinutes(1)),
            )
            alertLifecycleAdapter.activate(
                SaveAccountBidNoticeAlertCommand(accountId, noticeId, DETECTED_AT.plusMinutes(2)),
            )
        }
        insertPublication(noticeId)
        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }

        assertThat(notificationCount()).isZero()
        assertThat(dispatchedAt(pastEventId)).isEqualTo(DISPATCHED_AT)

        insertEvent(
            "CORRECTED",
            noticeId,
            noticeId,
            "future:$noticeId",
            detectedAt = DETECTED_AT.plusMinutes(3),
        )
        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }

        assertThat(notificationCount()).isEqualTo(1)
        assertThat(notification(accountId)).containsEntry("type", "BID_NOTICE_CORRECTED")
    }

    @Test
    fun `수신자 없이 완료한 사건은 이후 신규 등록과 재처리에도 소급 전달하지 않는다`() {
        val noticeId = insertNotice("NO-RECIPIENT-REPLAY")
        insertPublication(noticeId)
        val eventId = insertEvent("CORRECTED", noticeId, noticeId, "no-recipient:$noticeId")

        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }

        assertThat(notificationCount()).isZero()
        assertThat(dispatchedAt(eventId)).isEqualTo(DISPATCHED_AT)

        val accountId = insertAccount("late-recipient@example.com")
        transaction.executeWithoutResult {
            alertLifecycleAdapter.activate(
                SaveAccountBidNoticeAlertCommand(accountId, noticeId, DETECTED_AT.plusMinutes(1)),
            )
            service.dispatchPublishedNotices(setOf(noticeId))
        }

        assertThat(notificationCount()).isZero()
        assertThat(dispatchedAt(eventId)).isEqualTo(DISPATCHED_AT)
    }

    @Test
    fun `취소공고는 공개 후 활성 구독자에게만 한 번 전달한다`() {
        val noticeId = insertNotice("CANCEL-FLOW", publishedAt = DETECTED_AT.minusDays(1))
        val subscribed = insertAccount("cancel-on@example.com")
        val released = insertAccount("cancel-off@example.com")
        insertAlert(subscribed, noticeId, DETECTED_AT.minusMinutes(2))
        insertAlert(released, noticeId, DETECTED_AT.minusMinutes(2), DETECTED_AT.minusMinutes(1))
        val cancellation = correctionCommand("CANCEL-FLOW", DETECTED_AT).copy(status = BidNoticeStatus.CANCELLED)

        transaction.executeWithoutResult {
            recordingService.recordAppliedNotices(listOf(cancellation), setOf(cancellation.key), DETECTED_AT)
        }
        assertThat(notificationCount()).isZero()
        insertPublication(noticeId)
        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }
        transaction.executeWithoutResult {
            recordingService.recordAppliedNotices(listOf(cancellation), setOf(cancellation.key), DETECTED_AT.plusMinutes(1))
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_notice_alert_events", Int::class.java)).isEqualTo(1)
        assertThat(notificationAccountIds()).containsExactly(subscribed)
        assertThat(notification(subscribed))
            .containsEntry("type", "BID_NOTICE_CANCELLED")
            .containsEntry("resource_id", noticeId)
            .containsEntry("title_snapshot", "입찰공고가 취소되었습니다")
            .containsEntry("body_snapshot", "공고 CANCEL-FLOW")
            .containsEntry("action_path_snapshot", "/bid-notices/$noticeId")
    }

    @ParameterizedTest
    @ValueSource(strings = ["CORRECTED", "CANCELLED"])
    fun `새 차수의 정정과 취소는 옛 차수 등록자에게도 계정마다 한 번 전달한다`(type: String) {
        val first = insertNotice("ROUND", order = "000")
        val deletedRound = insertNotice("ROUND", order = "001")
        jdbc.update("UPDATE bid_notices SET deleted_at = ? WHERE id = ?", DETECTED_AT.minusMinutes(1), deletedRound)
        // 자릿수가 다른 차수도 숫자 순서로 앞뒤를 가린다.
        val second = insertNotice("ROUND", order = "99")
        val target = insertNotice("ROUND", order = "100")
        val later = insertNotice("ROUND", order = "101")
        val unordered = insertNotice("ROUND", order = "A1")
        val otherNumber = insertNotice("OTHER-ROUND", order = "000")
        insertPublication(target)
        val both = insertAccount("both-rounds@example.com")
        val firstOnly = insertAccount("first-round@example.com")
        val secondOnly = insertAccount("second-round@example.com")
        val deletedOnly = insertAccount("deleted-round@example.com")
        val unorderedOnly = insertAccount("unordered-round@example.com")
        val released = insertAccount("released-round@example.com")
        val laterOnly = insertAccount("later-round@example.com")
        val other = insertAccount("other-number@example.com")
        insertAlert(both, first, DETECTED_AT.minusMinutes(3))
        insertAlert(both, second, DETECTED_AT.minusMinutes(2))
        insertAlert(firstOnly, first, DETECTED_AT.minusMinutes(3))
        insertAlert(secondOnly, second, DETECTED_AT.minusMinutes(3))
        insertAlert(deletedOnly, deletedRound, DETECTED_AT.minusMinutes(3))
        insertAlert(unorderedOnly, unordered, DETECTED_AT.minusMinutes(3))
        insertAlert(released, first, DETECTED_AT.minusMinutes(3), DETECTED_AT.minusMinutes(1))
        insertAlert(laterOnly, later, DETECTED_AT.minusMinutes(3))
        insertAlert(other, otherNumber, DETECTED_AT.minusMinutes(3))
        insertEvent(type, target, target, "round:$type:$target")

        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(target)) }

        assertThat(notificationAccountIds()).containsExactlyInAnyOrder(both, firstOnly, secondOnly)
        assertThat(notification(firstOnly))
            .containsEntry("type", "BID_NOTICE_$type")
            .containsEntry("resource_id", target)
    }

    @Test
    fun `연속 정정은 각각 전달하고 같은 변경 시각 재처리는 최초 사건과 알림을 보존한다`() {
        val noticeId = insertNotice("CORRECTION-FLOW", publishedAt = DETECTED_AT.minusDays(1))
        insertPublication(noticeId)
        val accountId = insertAccount("correction-flow@example.com")
        insertAlert(accountId, noticeId, DETECTED_AT.minusMinutes(1))
        val firstChangedAt = DETECTED_AT.minusHours(2)
        val secondChangedAt = DETECTED_AT.minusHours(1)

        transaction.executeWithoutResult {
            recordingService.recordAppliedNotices(
                listOf(correctionCommand("CORRECTION-FLOW", firstChangedAt)),
                setOf(BidNoticeSourceKey("CORRECTION-FLOW", "000")),
                DETECTED_AT,
            )
        }
        transaction.executeWithoutResult {
            recordingService.recordAppliedNotices(
                listOf(correctionCommand("CORRECTION-FLOW", secondChangedAt)),
                setOf(BidNoticeSourceKey("CORRECTION-FLOW", "000")),
                DETECTED_AT.plusMinutes(1),
            )
        }
        transaction.executeWithoutResult {
            recordingService.recordAppliedNotices(
                listOf(correctionCommand("CORRECTION-FLOW", firstChangedAt)),
                setOf(BidNoticeSourceKey("CORRECTION-FLOW", "000")),
                DETECTED_AT.plusMinutes(2),
            )
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_notice_alert_events", Int::class.java)).isEqualTo(2)
        assertThat(notificationCount()).isEqualTo(2)
        assertThat(
            jdbc.queryForList(
                "SELECT source_occurred_at FROM bid_notice_alert_events ORDER BY source_occurred_at",
                OffsetDateTime::class.java,
            ),
        ).containsExactly(firstChangedAt, secondChangedAt)
        assertThat(
            jdbc.queryForObject(
                "SELECT detected_at FROM bid_notice_alert_events WHERE source_occurred_at=?",
                OffsetDateTime::class.java,
                firstChangedAt,
            ),
        ).isEqualTo(DETECTED_AT)
    }

    @Test
    fun `사건 기록 뒤 계정 알림 저장이 실패하면 신규 사건도 함께 취소한다`() {
        val noticeId = insertNotice("RECORDING-ROLLBACK", publishedAt = DETECTED_AT.minusDays(1))
        insertPublication(noticeId)
        val accountId = insertAccount("recording-rollback@example.com")
        insertAlert(accountId, noticeId, DETECTED_AT.minusMinutes(1))
        jdbc.execute(
            """
            CREATE FUNCTION fail_recorded_notification_insert() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
            BEGIN RAISE EXCEPTION 'forced recorded notification failure'; END ${'$'}${'$'}
            """.trimIndent(),
        )
        jdbc.execute(
            "CREATE TRIGGER fail_recorded_notification_insert BEFORE INSERT ON account_notifications " +
                "FOR EACH STATEMENT EXECUTE FUNCTION fail_recorded_notification_insert()",
        )

        assertThatThrownBy {
            transaction.executeWithoutResult {
                recordingService.recordAppliedNotices(
                    listOf(correctionCommand("RECORDING-ROLLBACK", DETECTED_AT.minusHours(1))),
                    setOf(BidNoticeSourceKey("RECORDING-ROLLBACK", "000")),
                    DETECTED_AT,
                )
            }
        }.isInstanceOf(RuntimeException::class.java)

        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_notice_alert_events", Int::class.java)).isZero()
        assertThat(notificationCount()).isZero()
    }

    @Test
    fun `명시한 이전 공고번호가 늦게 수집되면 같은 번호의 최신 후보만 연결하고 재처리는 한 사건으로 남긴다`() {
        val targetId =
            insertNotice(
                number = "DELAYED-TARGET",
                publishedAt = DETECTED_AT.minusHours(1),
                isReannouncement = true,
                previousNo = "DELAYED-PREVIOUS",
            )
        val targetCommand = reannouncementCommand("DELAYED-TARGET", "000", "DELAYED-PREVIOUS", DETECTED_AT.minusHours(1))
        transaction.executeWithoutResult {
            recordingService.recordAppliedNotices(listOf(targetCommand), setOf(targetCommand.key), DETECTED_AT)
        }
        assertThat(jdbc.queryForObject("SELECT previous_bid_notice_id FROM bid_notices WHERE id=?", Long::class.java, targetId)).isNull()

        insertNotice("DELAYED-TARGET", "001", DETECTED_AT.minusHours(2))
        insertNotice("DELAYED-PREVIOUS", "001", DETECTED_AT.minusHours(3))
        val expectedPreviousId = insertNotice("DELAYED-PREVIOUS", "002", DETECTED_AT.minusHours(2))
        val previousCommand =
            BidNoticeUpsertCommand(
                bidNtceNo = "DELAYED-PREVIOUS",
                bidNtceOrd = "002",
                sourceVersionAt = DETECTED_AT,
                noticeName = "공고 DELAYED-PREVIOUS",
                noticePublishedAt = DETECTED_AT.minusHours(2),
            )

        repeat(2) {
            transaction.executeWithoutResult {
                recordingService.recordAppliedNotices(listOf(previousCommand), setOf(previousCommand.key), DETECTED_AT.plusMinutes(1))
            }
        }

        assertThat(jdbc.queryForObject("SELECT previous_bid_notice_id FROM bid_notices WHERE id=?", Long::class.java, targetId))
            .isEqualTo(expectedPreviousId)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_notice_alert_events", Int::class.java)).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT followed_bid_notice_id FROM bid_notice_alert_events WHERE target_bid_notice_id=?",
                Long::class.java,
                targetId,
            ),
        ).isEqualTo(expectedPreviousId)
    }

    @Test
    fun `재공고는 이전 공고 등록자에게 새 공고를 자원으로 알리고 수신자 없는 사건도 완료한다`() {
        val previousId = insertNotice("PREVIOUS")
        val targetId = insertNotice("TARGET")
        insertPublication(targetId)
        val accountId = insertAccount("previous-follower@example.com")
        insertAlert(accountId, previousId, DETECTED_AT.minusMinutes(1))
        val reannouncementId = insertEvent("REANNOUNCED", previousId, targetId, "reannounced:$targetId")
        val noRecipientId = insertEvent("CORRECTED", targetId, targetId, "corrected:$targetId")

        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(targetId)) }

        val notification = notification(accountId)
        assertThat(notification).containsEntry("type", "BID_NOTICE_REANNOUNCED")
        assertThat(notification).containsEntry("resource_id", targetId)
        assertThat(dispatchedAt(reannouncementId)).isEqualTo(DISPATCHED_AT)
        assertThat(dispatchedAt(noRecipientId)).isEqualTo(DISPATCHED_AT)
    }

    @Test
    fun `여러 결과 사건과 여러 계정을 한 번씩 전달하고 재처리해도 늘지 않는다`() {
        val noticeId = insertNotice("MULTIPLE")
        insertPublication(noticeId)
        val accounts = listOf(insertAccount("multi-1@example.com"), insertAccount("multi-2@example.com"))
        accounts.forEach { insertAlert(it, noticeId, DETECTED_AT.minusMinutes(1)) }
        val firstResultId = insertResult(noticeId, "1")
        val secondResultId = insertResult(noticeId, "2")
        insertEvent("RESULT_COMPLETED", noticeId, noticeId, "result:$firstResultId", firstResultId)
        insertEvent("RESULT_COMPLETED", noticeId, noticeId, "result:$secondResultId", secondResultId)

        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }
        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }

        assertThat(notificationCount()).isEqualTo(4)
        assertThat(jdbc.queryForList("SELECT DISTINCT created_at FROM account_notifications")).hasSize(1)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM bid_notice_alert_events WHERE dispatched_at=?", Int::class.java, DISPATCHED_AT),
        ).isEqualTo(2)
    }

    @Test
    fun `같은 계정의 사건 알림이 이미 있으면 최초 값을 유지하고 사건은 완료한다`() {
        val noticeId = insertNotice("EXISTING-NOTI")
        insertPublication(noticeId)
        val accountId = insertAccount("existing-notification@example.com")
        insertAlert(accountId, noticeId, DETECTED_AT.minusMinutes(1))
        val eventId = insertEvent("CORRECTED", noticeId, noticeId, "existing:$noticeId")
        jdbc.update(
            """
            INSERT INTO account_notifications(
                account_id,type,resource_id,deduplication_key,title_snapshot,body_snapshot,action_path_snapshot,created_at
            ) VALUES (?,?,?,?,?,?,?,?)
            """.trimIndent(),
            accountId,
            "BID_NOTICE_CORRECTED",
            noticeId,
            "existing:$noticeId",
            "최초 제목",
            "최초 본문",
            "/bid-notices/$noticeId",
            DETECTED_AT,
        )

        transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }

        assertThat(notificationCount()).isEqualTo(1)
        assertThat(notification(accountId))
            .containsEntry("title_snapshot", "최초 제목")
            .containsEntry("body_snapshot", "최초 본문")
        assertThat(dispatchedAt(eventId)).isEqualTo(DISPATCHED_AT)
    }

    @Test
    fun `사건 완료 갱신 실패는 앞서 저장한 계정 알림도 취소한다`() {
        val noticeId = insertNotice("ROLLBACK")
        insertPublication(noticeId)
        val accountId = insertAccount("rollback@example.com")
        insertAlert(accountId, noticeId, DETECTED_AT.minusMinutes(1))
        val eventId = insertEvent("CORRECTED", noticeId, noticeId, "rollback:$noticeId")
        jdbc.execute(
            """
            CREATE FUNCTION fail_event_dispatch() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
            BEGIN RAISE EXCEPTION 'forced dispatch failure'; END ${'$'}${'$'}
            """.trimIndent(),
        )
        jdbc.execute(
            "CREATE TRIGGER fail_event_dispatch BEFORE UPDATE OF dispatched_at ON bid_notice_alert_events " +
                "FOR EACH STATEMENT EXECUTE FUNCTION fail_event_dispatch()",
        )

        assertThatThrownBy {
            transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }
        }.isInstanceOf(RuntimeException::class.java)

        assertThat(notificationCount()).isZero()
        assertThat(dispatchedAt(eventId)).isNull()
    }

    @Test
    fun `계정 알림 저장 실패는 사건을 전달 완료로 바꾸지 않는다`() {
        val noticeId = insertNotice("INSERT-ROLLBACK")
        insertPublication(noticeId)
        val accountId = insertAccount("insert-rollback@example.com")
        insertAlert(accountId, noticeId, DETECTED_AT.minusMinutes(1))
        val eventId = insertEvent("CORRECTED", noticeId, noticeId, "insert-rollback:$noticeId")
        jdbc.execute(
            """
            CREATE FUNCTION fail_notification_insert() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
            BEGIN RAISE EXCEPTION 'forced notification failure'; END ${'$'}${'$'}
            """.trimIndent(),
        )
        jdbc.execute(
            "CREATE TRIGGER fail_notification_insert BEFORE INSERT ON account_notifications " +
                "FOR EACH STATEMENT EXECUTE FUNCTION fail_notification_insert()",
        )

        assertThatThrownBy {
            transaction.executeWithoutResult { service.dispatchPublishedNotices(setOf(noticeId)) }
        }.isInstanceOf(RuntimeException::class.java)

        assertThat(notificationCount()).isZero()
        assertThat(dispatchedAt(eventId)).isNull()
    }

    @Test
    fun `사건 생성이 먼저 잠가도 뒤이은 공개 처리에서 보류 사건을 전달한다`() {
        verifyPublicationRace(eventFirst = true)
    }

    @Test
    fun `공개 처리가 먼저 잠가도 뒤이은 사건 생성에서 즉시 전달한다`() {
        verifyPublicationRace(eventFirst = false)
    }

    @Test
    fun `알림 해제가 먼저 등록 행을 잠그면 현재 해제 상태를 확인해 수신자에서 제외한다`() {
        verifyDeactivateRace(dispatchFirst = false)
    }

    @Test
    fun `사건 전달이 먼저 등록 행을 잠그면 그 시점의 활성 상태로 알림을 만든다`() {
        verifyDeactivateRace(dispatchFirst = true)
    }

    private fun verifyPublicationRace(eventFirst: Boolean) {
        val noticeId = insertNotice("RACE-$eventFirst")
        val accountId = insertAccount("race-$eventFirst@example.com")
        insertAlert(accountId, noticeId, DETECTED_AT.minusMinutes(1))
        val runId = insertRun()
        insertNearlyCompleteRequirements(noticeId, runId)
        val firstLocked = CountDownLatch(1)
        val secondReady = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first =
                executor.submit {
                    transaction.executeWithoutResult {
                        jdbc.queryForObject("SELECT id FROM bid_notices WHERE id=? FOR UPDATE", Long::class.java, noticeId)
                        firstLocked.countDown()
                        check(secondReady.await(10, TimeUnit.SECONDS))
                        if (eventFirst) recordAndDispatch(noticeId) else publishAndDispatch(noticeId, runId)
                    }
                }
            val second =
                executor.submit {
                    check(firstLocked.await(10, TimeUnit.SECONDS))
                    secondReady.countDown()
                    transaction.executeWithoutResult {
                        if (eventFirst) publishAndDispatch(noticeId, runId) else recordAndDispatch(noticeId)
                    }
                }
            first.get(10, TimeUnit.SECONDS)
            second.get(10, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }

        assertThat(notificationCount()).isEqualTo(1)
        assertThat(notification(accountId)).containsEntry("resource_id", noticeId)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_notice_alert_events WHERE dispatched_at IS NOT NULL", Int::class.java))
            .isEqualTo(1)
    }

    private fun verifyDeactivateRace(dispatchFirst: Boolean) {
        val noticeId = insertNotice("DEACTIVATE-$dispatchFirst")
        insertPublication(noticeId)
        val accountId = insertAccount("deactivate-$dispatchFirst@example.com")
        insertAlert(accountId, noticeId, DETECTED_AT.minusMinutes(1))
        insertEvent("CORRECTED", noticeId, noticeId, "deactivate:$dispatchFirst:$noticeId")
        val firstLocked = CountDownLatch(1)
        val secondReady = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first =
                executor.submit {
                    transaction.executeWithoutResult {
                        if (dispatchFirst) {
                            jdbc.queryForObject("SELECT id FROM bid_notices WHERE id=? FOR UPDATE", Long::class.java, noticeId)
                            jdbc.queryForObject(
                                "SELECT account_id FROM account_bid_notice_alerts WHERE account_id=? AND bid_notice_id=? FOR UPDATE",
                                Long::class.java,
                                accountId,
                                noticeId,
                            )
                        } else {
                            alertLifecycleAdapter.deactivate(
                                DisableAccountBidNoticeAlertCommand(accountId, noticeId, DISPATCHED_AT.minusMinutes(1)),
                            )
                        }
                        firstLocked.countDown()
                        check(secondReady.await(10, TimeUnit.SECONDS))
                        if (dispatchFirst) service.dispatchPublishedNotices(setOf(noticeId))
                    }
                }
            val second =
                executor.submit {
                    check(firstLocked.await(10, TimeUnit.SECONDS))
                    secondReady.countDown()
                    transaction.executeWithoutResult {
                        if (dispatchFirst) {
                            alertLifecycleAdapter.deactivate(
                                DisableAccountBidNoticeAlertCommand(accountId, noticeId, DISPATCHED_AT.plusMinutes(1)),
                            )
                        } else {
                            service.dispatchPublishedNotices(setOf(noticeId))
                        }
                    }
                }
            first.get(10, TimeUnit.SECONDS)
            second.get(10, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }

        assertThat(notificationCount()).isEqualTo(if (dispatchFirst) 1 else 0)
        assertThat(jdbc.queryForObject("SELECT disabled_at IS NOT NULL FROM account_bid_notice_alerts", Boolean::class.java)).isTrue()
        assertThat(jdbc.queryForObject("SELECT dispatched_at IS NOT NULL FROM bid_notice_alert_events", Boolean::class.java)).isTrue()
    }

    private fun recordAndDispatch(noticeId: Long) {
        recordingAdapter.commit(
            BidNoticeAlertEventCommitCommand(
                reannouncementRelations = emptyList(),
                events =
                    listOf(
                        BidNoticeAlertEventRecord(
                            eventType = BidNoticeAlertEventType.CORRECTED,
                            followedBidNoticeId = noticeId,
                            targetBidNoticeId = noticeId,
                            deduplicationKey = "race-event:$noticeId",
                            sourceOccurredAt = DETECTED_AT,
                            detectedAt = DETECTED_AT,
                            titleSnapshot = "경합 제목",
                            bodySnapshot = "경합 본문",
                            actionPathSnapshot = "/bid-notices/$noticeId",
                        ),
                    ),
            ),
        )
        service.dispatchPublishedNotices(setOf(noticeId))
    }

    private fun runConcurrentNoticeCollections(
        firstCommand: BidNoticeUpsertCommand,
        secondCommand: BidNoticeUpsertCommand,
    ) {
        val firstBackendPid = CompletableFuture<Int>()
        val secondBackendPid = CompletableFuture<Int>()
        val firstPrepared = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondPrepareStarted = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first =
                executor.submit<Throwable?> {
                    runCatching {
                        collectNoticeInProductionOrder(
                            command = firstCommand,
                            onTransactionStarted = { firstBackendPid.complete(currentBackendPid()) },
                            afterPrepare = {
                                firstPrepared.countDown()
                                check(releaseFirst.await(30, TimeUnit.SECONDS))
                            },
                        )
                    }.exceptionOrNull()
                }
            assertThat(firstPrepared.await(10, TimeUnit.SECONDS)).isTrue()
            val second =
                executor.submit<Throwable?> {
                    runCatching {
                        collectNoticeInProductionOrder(
                            command = secondCommand,
                            onTransactionStarted = { secondBackendPid.complete(currentBackendPid()) },
                            beforePrepare = { secondPrepareStarted.countDown() },
                        )
                    }.exceptionOrNull()
                }
            assertThat(secondPrepareStarted.await(10, TimeUnit.SECONDS)).isTrue()
            assertSecondTransactionWaitsForFirst(
                firstBackendPid.get(10, TimeUnit.SECONDS),
                secondBackendPid.get(10, TimeUnit.SECONDS),
            )

            releaseFirst.countDown()
            assertThat(first.get(30, TimeUnit.SECONDS)).isNull()
            assertThat(second.get(30, TimeUnit.SECONDS)).isNull()
        } finally {
            releaseFirst.countDown()
            executor.shutdownNow()
        }
    }

    /** 별도 연결에서 두 번째 수집이 첫 번째 수집의 공고 처리 순서를 실제로 기다리는지 제한 시간 안에 확인한다. */
    private fun assertSecondTransactionWaitsForFirst(
        firstBackendPid: Int,
        secondBackendPid: Int,
    ) {
        await()
            .atMost(Duration.ofSeconds(10))
            .pollInterval(Duration.ofMillis(20))
            .untilAsserted {
                val waitState =
                    jdbc.queryForMap(
                        """
                        SELECT ? = ANY(pg_blocking_pids(?)) AS blocked_by_first, wait_event_type
                        FROM pg_stat_activity
                        WHERE pid = ?
                        """.trimIndent(),
                        firstBackendPid,
                        secondBackendPid,
                        secondBackendPid,
                    )
                assertThat(waitState["blocked_by_first"]).isEqualTo(true)
                assertThat(waitState["wait_event_type"]).isEqualTo("Lock")
            }
    }

    private fun currentBackendPid(): Int = requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java))

    private fun collectNoticeInProductionOrder(
        command: BidNoticeUpsertCommand,
        detectedAt: OffsetDateTime = DETECTED_AT,
        onTransactionStarted: () -> Unit = {},
        beforePrepare: () -> Unit = {},
        afterPrepare: () -> Unit = {},
    ) {
        transaction.executeWithoutResult {
            onTransactionStarted()
            beforePrepare()
            recordingService.prepareForNoticeUpsert(listOf(command))
            afterPrepare()
            val upsertResult = bidNoticePersistencePort.upsertAll(listOf(command))
            if (upsertResult.appliedNoticeKeys.isNotEmpty()) {
                recordingService.recordAppliedNotices(listOf(command), upsertResult.appliedNoticeKeys, detectedAt)
            }
        }
    }

    private fun publishAndDispatch(
        noticeId: Long,
        runId: Long,
    ) {
        val published =
            publicationAdapter.project(
                listOf(
                    BidNoticeUserPublicationFact(
                        bidNoticeId = noticeId,
                        requirementType = BidNoticeUserPublicationRequirementType.LICENSE_LIMIT,
                        outcome = BidNoticeUserPublicationOutcome.HAS_ROWS,
                        evidenceKind = BidNoticeUserPublicationEvidenceKind.ENRICHMENT_STATUS,
                        evidenceCollectionRunId = runId,
                        sourceAttemptedAt = DETECTED_AT,
                    ),
                ),
            )
        service.dispatchPublishedNotices(published)
    }

    private fun insertRun(): Long =
        id(
            """
            INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end,status,started_at)
            VALUES (?,'INCREMENTAL',?,?,'RUNNING',?) RETURNING id
            """.trimIndent(),
            "race-${UUID.randomUUID()}",
            DETECTED_AT.minusDays(1),
            DETECTED_AT,
            DETECTED_AT.minusHours(1),
        )

    private fun insertNearlyCompleteRequirements(
        noticeId: Long,
        runId: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_user_publication_requirements(
                bid_notice_id,requirement_type,first_attempted_at,first_outcome,evidence_kind,
                evidence_collection_run_id,created_at,updated_at
            ) VALUES
                (?,'LICENSE_LIMIT',NULL,NULL,NULL,NULL,?,?),
                (?,'PARTICIPATION_REGION',?,'HAS_ROWS','ENRICHMENT_STATUS',?, ?,?),
                (?,'BASE_AMOUNT',?,'HAS_ROWS','BASE_AMOUNT_TARGET',?, ?,?)
            """.trimIndent(),
            noticeId,
            DETECTED_AT,
            DETECTED_AT,
            noticeId,
            DETECTED_AT.minusMinutes(2),
            runId,
            DETECTED_AT,
            DETECTED_AT,
            noticeId,
            DETECTED_AT.minusMinutes(1),
            runId,
            DETECTED_AT,
            DETECTED_AT,
        )
    }

    private fun insertNotice(
        number: String,
        order: String = "000",
        publishedAt: OffsetDateTime? = null,
        isReannouncement: Boolean = false,
        previousNo: String? = null,
    ): Long =
        id(
            "INSERT INTO bid_notices(" +
                "bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,notice_published_at,is_reannouncement,previous_bid_notice_no" +
                ") VALUES (?,?,?,'CONSTRUCTION','NORMAL',?,?,?) RETURNING id",
            number,
            order,
            "공고 $number",
            publishedAt,
            isReannouncement,
            previousNo,
        )

    private fun correctionCommand(
        number: String,
        changedAt: OffsetDateTime,
    ) = BidNoticeUpsertCommand(
        bidNtceNo = number,
        bidNtceOrd = "000",
        sourceVersionAt = changedAt,
        noticeName = "공고 $number",
        noticePublishedAt = DETECTED_AT.minusDays(1),
        status = BidNoticeStatus.MODIFIED,
        noticeChangedAt = changedAt,
    )

    private fun reannouncementCommand(
        number: String,
        order: String,
        previousNo: String,
        publishedAt: OffsetDateTime,
    ) = BidNoticeUpsertCommand(
        bidNtceNo = number,
        bidNtceOrd = order,
        sourceVersionAt = publishedAt,
        noticeName = "공고 $number",
        noticePublishedAt = publishedAt,
        isReannouncement = true,
        previousBidNoticeNo = previousNo,
    )

    private fun collectedNoticeCommand(
        number: String,
        order: String = "000",
        sourceVersionAt: OffsetDateTime,
        publishedAt: OffsetDateTime,
        reannouncement: Boolean = false,
        previousNo: String? = null,
    ) = BidNoticeUpsertCommand(
        bidNtceNo = number,
        bidNtceOrd = order,
        sourceVersionAt = sourceVersionAt,
        noticeName = "공고 $number-$order",
        noticePublishedAt = publishedAt,
        isReannouncement = reannouncement,
        previousBidNoticeNo = previousNo,
    )

    private fun insertPublication(noticeId: Long) {
        jdbc.update("INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)", noticeId, DETECTED_AT)
    }

    private fun insertAccount(
        email: String,
        status: String = "ACTIVE",
        deleted: Boolean = false,
    ): Long =
        id("INSERT INTO accounts(email,status,deleted_at) VALUES (?,?,?) RETURNING id", email, status, DISPATCHED_AT.takeIf { deleted })

    private fun insertAlert(
        accountId: Long,
        noticeId: Long,
        registeredAt: OffsetDateTime,
        disabledAt: OffsetDateTime? = null,
    ) {
        val updatedAt = disabledAt ?: registeredAt
        jdbc.update(
            """
            INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,disabled_at,created_at,updated_at)
            VALUES (?,?,?,?,?,?)
            """.trimIndent(),
            accountId,
            noticeId,
            registeredAt,
            disabledAt,
            registeredAt,
            updatedAt,
        )
    }

    private fun insertResult(
        noticeId: Long,
        classification: String = "1",
    ): Long =
        id(
            "INSERT INTO bid_notice_results(bid_notice_id,bid_clsfc_no,rbid_no,result_status) " +
                "VALUES (?,?,'001','OPENED') RETURNING id",
            noticeId,
            classification,
        )

    private fun insertEvent(
        type: String,
        followedNoticeId: Long,
        targetNoticeId: Long,
        deduplicationKey: String,
        resultId: Long? = null,
        detectedAt: OffsetDateTime = DETECTED_AT,
    ): Long =
        id(
            """
            INSERT INTO bid_notice_alert_events(
                event_type,followed_bid_notice_id,target_bid_notice_id,bid_notice_result_id,deduplication_key,
                source_occurred_at,detected_at,title_snapshot,body_snapshot,action_path_snapshot
            ) VALUES (?,?,?,?,?,?,?,?,?,?) RETURNING id
            """.trimIndent(),
            type,
            followedNoticeId,
            targetNoticeId,
            resultId,
            deduplicationKey,
            detectedAt,
            detectedAt,
            "제목 $type",
            "본문 $type",
            "/bid-notices/$targetNoticeId",
        )

    private fun notificationCount(): Int =
        requireNotNull(jdbc.queryForObject("SELECT count(*) FROM account_notifications", Int::class.java))

    private fun notificationAccountIds(): List<Long> =
        jdbc.queryForList("SELECT account_id FROM account_notifications ORDER BY account_id", Long::class.java)

    private fun notification(accountId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT type,resource_id,title_snapshot,body_snapshot,action_path_snapshot,created_at " +
                "FROM account_notifications WHERE account_id=?",
            accountId,
        )

    private fun noticeId(
        number: String,
        order: String = "000",
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT id FROM bid_notices WHERE bid_ntce_no=? AND bid_ntce_ord=?",
                Long::class.java,
                number,
                order,
            ),
        )

    private fun previousNoticeId(targetNoticeId: Long): Long? =
        jdbc.queryForObject(
            "SELECT previous_bid_notice_id FROM bid_notices WHERE id=?",
            Long::class.java,
            targetNoticeId,
        )

    private fun reannouncementEventCount(targetNoticeId: Long): Int =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT count(*) FROM bid_notice_alert_events WHERE event_type='REANNOUNCED' AND target_bid_notice_id=?",
                Int::class.java,
                targetNoticeId,
            ),
        )

    private fun dispatchedReannouncementEventCount(targetNoticeId: Long): Int =
        requireNotNull(
            jdbc.queryForObject(
                """
                SELECT count(*)
                FROM bid_notice_alert_events
                WHERE event_type='REANNOUNCED'
                  AND target_bid_notice_id=?
                  AND dispatched_at IS NOT NULL
                """.trimIndent(),
                Int::class.java,
                targetNoticeId,
            ),
        )

    private fun dispatchedAt(eventId: Long): OffsetDateTime? =
        jdbc.queryForObject("SELECT dispatched_at FROM bid_notice_alert_events WHERE id=?", OffsetDateTime::class.java, eventId)

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java, *args))

    private companion object {
        val DETECTED_AT: OffsetDateTime = OffsetDateTime.parse("2026-09-04T09:00:00Z")
        val DISPATCHED_AT: OffsetDateTime = OffsetDateTime.parse("2026-09-04T10:00:00Z")
    }
}
