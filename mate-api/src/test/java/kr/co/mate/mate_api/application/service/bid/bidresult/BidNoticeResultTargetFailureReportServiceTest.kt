package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultTargetFailureReportCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFailureRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFailureTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetFailurePort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultFailureInsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.OffsetDateTime

class BidNoticeResultTargetFailureReportServiceTest {
    @Test
    fun `PENDING 대상에는 실패 증거를 한 번 저장한다`() {
        val port = FakeFailurePort(target())
        val service = service(port)

        val result = service.report(command())

        assertThat(result.duplicate).isFalse()
        assertThat(result.failureEventId).isEqualTo(99)
        assertThat(port.inserted?.errorCode).isEqualTo("HTTP_503")
        assertThat(port.inserted?.failedPageNo).isEqualTo(2)
    }

    @Test
    fun `이미 EXTERNAL_FAILED인 대상은 동일 실패 증거를 멱등 반환한다`() {
        val port = FakeFailurePort(target(outcome = "EXTERNAL_FAILED"), failure())
        val service = service(port)

        val result = service.report(command())

        assertThat(result.duplicate).isTrue()
        assertThat(result.failureEventId).isEqualTo(99)
        assertThat(port.inserted).isNull()
    }

    @Test
    fun `EXTERNAL_FAILED인데 실패 증거가 없으면 C006이다`() {
        val service = service(FakeFailurePort(target(outcome = "EXTERNAL_FAILED")))

        val exception = assertThrows<MateException> { service.report(command()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    fun `immutable target identity가 다르면 C007이다`() {
        val service = service(FakeFailurePort(target(directRequestKey = "other")))

        val exception = assertThrows<MateException> { service.report(command()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    @Test
    fun `실패 page가 기대 payload 수를 넘으면 C001이다`() {
        val service = service(FakeFailurePort(target(expectedPayloadCount = 1)))

        val exception = assertThrows<MateException> { service.report(command()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    @Test
    fun `오류 코드는 허용 문자와 길이 계약을 지켜야 한다`() {
        val service = service(FakeFailurePort(target()))

        listOf("lowercase", "HAS SPACE", "A".repeat(101)).forEach { errorCode ->
            val exception = assertThrows<MateException> { service.report(command().copy(errorCode = errorCode)) }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
    }

    private fun service(
        port: FakeFailurePort,
        status: NaraCollectionRunOperationStatus = NaraCollectionRunOperationStatus.PENDING,
    ) = BidNoticeResultTargetFailureReportService(
        { _, _ -> status },
        port,
        kr.co.mate.mate_api.application.service.bid.collectionrange
            .ingestionOnlyFence(),
    )

    private fun command() =
        BidNoticeResultTargetFailureReportCommand(
            targetId = 10,
            collectionRunId = 1,
            sourceOperation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT,
            businessType = BidType.CONSTRUCTION,
            directRequestKey = "direct-10",
            failedPageNo = 2,
            errorType = BidNoticeResultExternalFailureType.REMOTE_SERVER_ERROR,
            errorCode = "HTTP_503",
            retryable = true,
            failedAt = OffsetDateTime.parse("2026-08-12T00:00:00Z"),
        )

    private fun target(
        outcome: String = "PENDING",
        directRequestKey: String = "direct-10",
        expectedPayloadCount: Int? = 2,
    ) = BidNoticeResultFailureTargetRecord(
        targetId = 10,
        collectionRunId = 1,
        sourceOperation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT,
        businessType = BidType.CONSTRUCTION,
        directRequestKey = directRequestKey,
        outcome = outcome,
        expectedPayloadCount = expectedPayloadCount,
    )

    private fun failure() = BidNoticeResultFailureRecord(99, 10, "direct-10", 2)

    private class FakeFailurePort(
        private val target: BidNoticeResultFailureTargetRecord?,
        private val failure: BidNoticeResultFailureRecord? = null,
    ) : BidNoticeResultTargetFailurePort {
        var inserted: BidNoticeResultFailureInsertCommand? = null

        override fun lockTarget(targetId: Long) = target

        override fun findFailure(targetId: Long) = failure

        override fun insertFailure(command: BidNoticeResultFailureInsertCommand): BidNoticeResultFailureRecord {
            inserted = command
            return BidNoticeResultFailureRecord(99, command.targetId, command.directRequestKey, command.failedPageNo)
        }
    }
}
