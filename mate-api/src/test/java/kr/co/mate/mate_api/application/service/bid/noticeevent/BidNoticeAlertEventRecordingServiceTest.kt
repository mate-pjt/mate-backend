package kr.co.mate.mate_api.application.service.bid.noticeevent

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.BidNoticeAlertEventRecordingPort
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventCommitCommand
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventRecordingContext
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeAlertEventType
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.model.BidNoticeEventNoticeFact
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.slf4j.LoggerFactory
import java.time.OffsetDateTime

class BidNoticeAlertEventRecordingServiceTest {
    private val logger = LoggerFactory.getLogger(BidNoticeAlertEventRecordingService::class.java) as Logger
    private val appender = ListAppender<ILoggingEvent>()
    private val port = RecordingPort()
    private val dispatchService = mock(BidNoticeAlertEventDispatchService::class.java)
    private val service = BidNoticeAlertEventRecordingService(port, dispatchService)

    @BeforeEach
    fun attachAppender() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun detachAppender() {
        logger.detachAppender(appender)
        appender.stop()
    }

    @Test
    fun `prepare before upsert delegates all source notices`() {
        val sourceNotices = listOf(command("PREPARE", "00"), command("PREPARE", "01"))

        service.prepareForNoticeUpsert(sourceNotices)

        assertThat(port.prepareRequests).containsExactly(sourceNotices)
    }

    @Test
    fun `empty prepare before upsert does not request locks`() {
        service.prepareForNoticeUpsert(emptyList())

        assertThat(port.prepareRequests).isEmpty()
    }

    @Test
    fun `only applied modified command with change time records correction`() {
        val applied = command("APPLIED", "00", status = BidNoticeStatus.MODIFIED, changedAt = CHANGED_AT)
        val unchanged = command("UNCHANGED", "00", status = BidNoticeStatus.MODIFIED, changedAt = CHANGED_AT.plusMinutes(1))
        port.context = context(fact(1, "APPLIED", "00"))

        service.recordAppliedNotices(listOf(applied, unchanged), setOf(applied.key), DETECTED_AT)

        val saved = captureCommit()
        val event = saved.events.single()
        assertThat(event.eventType).isEqualTo(BidNoticeAlertEventType.CORRECTED)
        assertThat(event.followedBidNoticeId).isEqualTo(1)
        assertThat(event.targetBidNoticeId).isEqualTo(1)
        assertThat(event.sourceOccurredAt).isEqualTo(CHANGED_AT)
        verify(dispatchService).dispatchPublishedNotices(setOf(1L))
    }

    @Test
    fun `실제 반영된 취소공고 중 변경 시각이 있는 차수만 알린다`() {
        val applied = command("CANCEL", "01", status = BidNoticeStatus.CANCELLED, changedAt = CHANGED_AT)
        val missingTime = command("CANCEL", "02", status = BidNoticeStatus.CANCELLED)
        val skipped = command("CANCEL", "03", status = BidNoticeStatus.CANCELLED, changedAt = CHANGED_AT)
        port.context = context(fact(1, "CANCEL", "01"), additionalTargets = listOf(fact(2, "CANCEL", "02")))

        service.recordAppliedNotices(listOf(applied, missingTime, skipped), setOf(applied.key, missingTime.key), DETECTED_AT)

        val event = captureCommit().events.single()
        assertThat(event.eventType).isEqualTo(BidNoticeAlertEventType.CANCELLED)
        assertThat(event.followedBidNoticeId).isEqualTo(1)
        assertThat(event.targetBidNoticeId).isEqualTo(1)
        assertThat(event.sourceOccurredAt).isEqualTo(CHANGED_AT)
        assertThat(event.deduplicationKey).isEqualTo("bid-notice:cancelled:1:${CHANGED_AT.toInstant()}")
        verify(dispatchService).dispatchPublishedNotices(setOf(1L))
    }

    @Test
    fun `발견 시각보다 늦은 취소만 제외하고 같은 시각의 취소는 기록하고 전달한다`() {
        val future = command("FUTURE", "00", status = BidNoticeStatus.CANCELLED, changedAt = DETECTED_AT.plusSeconds(1))
        val current = command("CURRENT", "00", status = BidNoticeStatus.CANCELLED, changedAt = DETECTED_AT)
        port.context = context(fact(1, "FUTURE", "00"), additionalTargets = listOf(fact(2, "CURRENT", "00")))

        service.recordAppliedNotices(listOf(future, current), setOf(future.key, current.key), DETECTED_AT)

        val event = captureCommit().events.single()
        assertThat(event.targetBidNoticeId).isEqualTo(2)
        assertThat(event.sourceOccurredAt).isEqualTo(DETECTED_AT)
        verify(dispatchService).dispatchPublishedNotices(setOf(2L))
    }

    @Test
    fun `발견 시각보다 늦은 정정과 취소만 공고 키와 시각 차이를 경고한다`() {
        val commands =
            listOf(
                command("CANCEL", "01", BidNoticeStatus.CANCELLED, DETECTED_AT.plusSeconds(1)),
                command("EDIT", "02", BidNoticeStatus.MODIFIED, DETECTED_AT.plusSeconds(2)),
                command("NORMAL", "00", BidNoticeStatus.NORMAL, DETECTED_AT.plusSeconds(3)),
            )
        port.context = context(fact(1, "CANCEL", "01"), additionalTargets = listOf(fact(2, "EDIT", "02"), fact(3, "NORMAL", "00")))

        service.recordAppliedNotices(commands, commands.map { it.key }.toSet(), DETECTED_AT)

        assertThat(captureCommit().events).isEmpty()
        assertThat(appender.list.map { it.level }).containsExactly(Level.WARN, Level.WARN)
        assertThat(appender.list.map { it.formattedMessage }).containsExactlyInAnyOrder(
            "[BID_NOTICE_ALERT_FUTURE_CHANGE_SKIPPED] noticeKey=CANCEL/01, aheadBy=PT1S",
            "[BID_NOTICE_ALERT_FUTURE_CHANGE_SKIPPED] noticeKey=EDIT/02, aheadBy=PT2S",
        )
    }

    @Test
    fun `explicit previous number never falls back to same notice number`() {
        val targetCommand = command("CURRENT", "02", reannouncement = true, previousNo = "EXACT")
        val target = fact(20, "CURRENT", "02", reannouncement = true, previousNo = "EXACT")
        val exact = fact(10, "EXACT", "01", publishedAt = PUBLISHED_AT.minusDays(2))
        val fallback = fact(11, "CURRENT", "01", publishedAt = PUBLISHED_AT.minusDays(1))
        port.context = context(target, candidates = listOf(exact, fallback))

        service.recordAppliedNotices(listOf(targetCommand), setOf(targetCommand.key), DETECTED_AT)

        val saved = captureCommit()
        val relation = saved.reannouncementRelations.single()
        assertThat(relation.targetBidNoticeId).isEqualTo(20)
        assertThat(relation.previousBidNoticeId).isEqualTo(10)
        assertThat(saved.events.single().followedBidNoticeId).isEqualTo(10)
    }

    @Test
    fun `unresolved explicit previous number remains unresolved without same number fallback`() {
        val targetCommand = command("CURRENT", "02", reannouncement = true, previousNo = "MISSING")
        val target = fact(20, "CURRENT", "02", reannouncement = true, previousNo = "MISSING")
        val fallback = fact(11, "CURRENT", "01", publishedAt = PUBLISHED_AT.minusDays(1))
        port.context = context(target, candidates = listOf(fallback))

        service.recordAppliedNotices(listOf(targetCommand), setOf(targetCommand.key), DETECTED_AT)

        val saved = captureCommit()
        assertThat(saved.reannouncementRelations).isEmpty()
        assertThat(saved.events).isEmpty()
        val logMessage = appender.list.single().formattedMessage
        assertThat(logMessage).contains("[BID_NOTICE_REANNOUNCEMENT_UNRESOLVED]")
        assertThat(logMessage).contains("count=1", "CURRENT/02")
        assertThat(logMessage).doesNotContain("공고 CURRENT-02")
    }

    @Test
    fun `missing previous number uses greatest lower numeric order and ignores nonnumeric order`() {
        val targetCommand = command("SAME", "10", reannouncement = true)
        val target = fact(20, "SAME", "10", reannouncement = true)
        val candidates =
            listOf(
                fact(1, "SAME", "9", publishedAt = PUBLISHED_AT.minusDays(1)),
                fact(2, "SAME", "08", publishedAt = PUBLISHED_AT.minusHours(1)),
                fact(3, "SAME", "X", publishedAt = PUBLISHED_AT.minusMinutes(1)),
            )
        port.context = context(target, candidates = candidates)

        service.recordAppliedNotices(listOf(targetCommand), setOf(targetCommand.key), DETECTED_AT)

        assertThat(captureCommit().reannouncementRelations.single().previousBidNoticeId).isEqualTo(1)
    }

    @Test
    fun `newly applied previous number retries only matching unresolved reannouncements`() {
        val previous = command("LATE", "00")
        val unresolved = fact(30, "NEW", "00", reannouncement = true, previousNo = "LATE")
        val previousFact = fact(10, "LATE", "00", publishedAt = PUBLISHED_AT.minusDays(1))
        port.context = context(previousFact, additionalTargets = listOf(unresolved), candidates = listOf(previousFact))

        service.recordAppliedNotices(listOf(previous), setOf(previous.key), DETECTED_AT)

        val saved = captureCommit()
        assertThat(port.loadRequests).containsExactly(setOf(previous.key) to setOf("LATE"))
        assertThat(saved.reannouncementRelations.single().targetBidNoticeId).isEqualTo(30)
        assertThat(saved.events.single().targetBidNoticeId).isEqualTo(30)
    }

    @Test
    fun `empty applied keys do not query or record events`() {
        service.recordAppliedNotices(listOf(command("UNCHANGED", "00")), emptySet(), DETECTED_AT)

        assertThat(port.loadRequests).isEmpty()
        assertThat(port.committed).isNull()
    }

    private fun captureCommit(): BidNoticeAlertEventCommitCommand = checkNotNull(port.committed)

    private fun context(
        target: BidNoticeEventNoticeFact,
        additionalTargets: List<BidNoticeEventNoticeFact> = emptyList(),
        candidates: List<BidNoticeEventNoticeFact> = emptyList(),
    ) = BidNoticeAlertEventRecordingContext(listOf(target) + additionalTargets, candidates)

    private fun fact(
        id: Long,
        number: String,
        order: String,
        publishedAt: OffsetDateTime = PUBLISHED_AT,
        reannouncement: Boolean = false,
        previousNo: String? = null,
    ) = BidNoticeEventNoticeFact(
        id = id,
        key = BidNoticeSourceKey(number, order),
        noticeName = "공고 $number-$order",
        noticePublishedAt = publishedAt,
        isReannouncement = reannouncement,
        previousBidNoticeNo = previousNo,
        previousBidNoticeId = null,
    )

    private fun command(
        number: String,
        order: String,
        status: BidNoticeStatus = BidNoticeStatus.NORMAL,
        changedAt: OffsetDateTime? = null,
        reannouncement: Boolean = false,
        previousNo: String? = null,
    ) = BidNoticeUpsertCommand(
        bidNtceNo = number,
        bidNtceOrd = order,
        sourceVersionAt = PUBLISHED_AT,
        noticeName = "공고 $number-$order",
        noticePublishedAt = PUBLISHED_AT,
        status = status,
        noticeChangedAt = changedAt,
        isReannouncement = reannouncement,
        previousBidNoticeNo = previousNo,
    )

    private companion object {
        val PUBLISHED_AT: OffsetDateTime = OffsetDateTime.parse("2026-09-04T08:00:00+09:00")
        val CHANGED_AT: OffsetDateTime = OffsetDateTime.parse("2026-09-04T08:30:00+09:00")
        val DETECTED_AT: OffsetDateTime = OffsetDateTime.parse("2026-09-04T09:00:00+09:00")
    }

    private class RecordingPort : BidNoticeAlertEventRecordingPort {
        lateinit var context: BidNoticeAlertEventRecordingContext
        val prepareRequests = mutableListOf<List<BidNoticeUpsertCommand>>()
        val loadRequests = mutableListOf<Pair<Set<BidNoticeSourceKey>, Set<String>>>()
        var committed: BidNoticeAlertEventCommitCommand? = null

        override fun prepareForNoticeUpsert(sourceNotices: List<BidNoticeUpsertCommand>) {
            prepareRequests += sourceNotices
        }

        override fun loadContext(
            appliedNoticeKeys: Set<BidNoticeSourceKey>,
            appliedNoticeNumbers: Set<String>,
        ): BidNoticeAlertEventRecordingContext {
            loadRequests += appliedNoticeKeys to appliedNoticeNumbers
            return context
        }

        override fun commit(recording: BidNoticeAlertEventCommitCommand) {
            committed = recording
        }
    }
}
