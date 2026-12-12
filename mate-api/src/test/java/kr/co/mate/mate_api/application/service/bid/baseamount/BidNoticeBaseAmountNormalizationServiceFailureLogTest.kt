package kr.co.mate.mate_api.application.service.bid.baseamount

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountNormalizationEvidencePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeFailure
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.slf4j.LoggerFactory
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

/** 원문 item 실패 코드가 운영 로그에 코드별 건수로 남는지 확인한다. */
class BidNoticeBaseAmountNormalizationServiceFailureLogTest {
    private val service =
        BidNoticeBaseAmountNormalizationService(
            evidencePort = mock(BidNoticeBaseAmountNormalizationEvidencePort::class.java),
            collectionStatePort = mock(BidNoticeBaseAmountCollectionStatePort::class.java),
            aValueStatePort = mock(BidNoticeAValueStatePort::class.java),
            aValueNormalizationService = mock(BidNoticeAValueNormalizationService::class.java),
            officialValueApplier = mock(BidNoticeBaseAmountOfficialValueApplier::class.java),
            completeSnapshotReconciler = mock(BidNoticeBaseAmountCompleteSnapshotReconciler::class.java),
        )
    private val logger = LoggerFactory.getLogger(BidNoticeBaseAmountNormalizationService::class.java) as Logger
    private val appender = ListAppender<ILoggingEvent>()
    private val checkedAt = OffsetDateTime.parse("2026-12-11T10:00:00+09:00")

    @BeforeEach
    fun setUp() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun tearDown() {
        logger.detachAppender(appender)
        appender.stop()
    }

    @DisplayName("item이 전부 실패하면 오류 코드별 건수를 한 줄로 남기고 공고번호는 남기지 않는다")
    @Test
    fun normalize_allItemsFailed_logsErrorCodeCounts() {
        val failures =
            listOf(
                failure(0, "NOTICE_NOT_FOUND"),
                failure(1, "INVALID_AMOUNT"),
                failure(2, "NOTICE_NOT_FOUND"),
            )

        service.normalize(command(failures))

        val event = appender.list.single()
        assertThat(event.level).isEqualTo(Level.WARN)
        assertThat(event.formattedMessage)
            .contains("[BASE_AMOUNT_NORMALIZE_ITEMS_FAILED]")
            .contains("sourcePayloadId=100")
            .contains("itemCount=3 failedItemCount=3")
            .contains("errorCodes=NOTICE_NOT_FOUND:2,INVALID_AMOUNT:1")
            .doesNotContain(BID_NTCE_NO)
    }

    @DisplayName("실패한 item이 없으면 로그를 남기지 않는다")
    @Test
    fun normalize_noFailures_logsNothing() {
        service.normalize(command(emptyList(), itemCount = 0))

        assertThat(appender.list).isEmpty()
    }

    private fun failure(
        index: Int,
        errorCode: String,
    ) = BidNoticeBaseAmountNormalizeFailure(index, BID_NTCE_NO, "000", errorCode, null, "실패", JsonMapper.builder().build().readTree("{}"))

    private fun command(
        failures: List<BidNoticeBaseAmountNormalizeFailure>,
        itemCount: Int = failures.size,
    ) = BidNoticeBaseAmountNormalizeCommand(
        sourcePayloadId = 100L,
        sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
        businessType = BidType.CONSTRUCTION,
        requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
        targetBidNoticeId = null,
        requestedBidNtceNo = null,
        requestedBidNtceOrd = null,
        itemCount = itemCount,
        excludedItemCount = 0,
        items = emptyList(),
        valueCandidates = emptyList(),
        completeSnapshot = null,
        failures = failures,
        candidates = emptyList(),
        sourcePayloadFetchedAt = checkedAt,
        checkedAt = checkedAt,
        normalizedAt = checkedAt,
    )

    private companion object {
        const val BID_NTCE_NO = "R26BK00000009"
    }
}
