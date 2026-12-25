package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResumeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResumeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountTechnicalStateResumeLockResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.function.Consumer

class BidNoticeBaseAmountCollectionTargetRecoveryServiceTest {
    @Test
    @DisplayName("마감일 30일째에는 NEEDS_REVIEW를 ACTIVE로 재개하고 업무 일정과 실패 감사 정보는 건드리지 않는다")
    fun resume_onLastAllowedDate_resetsOnlyTechnicalLifecycle() {
        val fixture = Fixture(Instant.parse("2026-07-31T14:59:59Z"))

        val result = fixture.service.resume(command())

        assertThat(result.technicalStatus).isEqualTo(BidNoticeBaseAmountTechnicalStatus.ACTIVE)
        assertThat(result.consecutiveFailureCount).isZero()
        assertThat(result.technicalRetryAt).isNull()
        assertThat(result.needsReviewAt).isNull()
        assertThat(fixture.resumeCommand)
            .isEqualTo(
                BidNoticeBaseAmountTechnicalStateResumeCommand(
                    bidNoticeId = BID_NOTICE_ID,
                    targetType = TARGET_TYPE,
                    resumedAt = OffsetDateTime.parse("2026-07-31T14:59:59Z"),
                ),
            )
    }

    @Test
    @DisplayName("마감일 30일 다음 날부터 일반 재개를 거부한다")
    fun resume_afterLastAllowedDate_rejectsWithoutUpdate() {
        val fixture = Fixture(Instant.parse("2026-07-31T15:00:00Z"))

        assertError(GlobalErrorCode.RESOURCE_CONFLICT) { fixture.service.resume(command()) }

        assertThat(fixture.resumeCommand).isNull()
    }

    @Test
    @DisplayName("0 이하 공고 ID는 조회 없이 C001로 거부한다")
    fun resume_nonPositiveId_rejectsWithC001() {
        val fixture = Fixture()

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            fixture.service.resume(command(bidNoticeId = 0))
        }

        assertThat(fixture.findCalled).isFalse()
    }

    @Test
    @DisplayName("대상이 없으면 C003을 반환한다")
    fun resume_missingTarget_rejectsWithC003() {
        val fixture = Fixture(target = null)

        assertError(GlobalErrorCode.RESOURCE_NOT_FOUND) { fixture.service.resume(command()) }
    }

    @Test
    @DisplayName("NEEDS_REVIEW가 아니거나 실패 횟수가 4 미만이면 C007이다")
    fun resume_ineligibleState_rejectsWithC007() {
        listOf(
            technicalTarget(technicalStatus = BidNoticeBaseAmountTechnicalStatus.ACTIVE),
            technicalTarget(consecutiveFailureCount = 3),
        ).forEach { target ->
            val fixture = Fixture(target = target)

            assertError(GlobalErrorCode.RESOURCE_CONFLICT) { fixture.service.resume(command()) }
            assertThat(fixture.resumeCommand).isNull()
        }
    }

    @Test
    @DisplayName("입찰마감일과 개찰일이 모두 없으면 C007이며 상태를 갱신하지 않는다")
    fun resume_missingRecheckBaseDate_rejectsWithC007() {
        val fixture = Fixture(target = technicalTarget(recheckBaseDate = null))

        assertError(GlobalErrorCode.RESOURCE_CONFLICT) { fixture.service.resume(command()) }

        assertThat(fixture.resumeCommand).isNull()
    }

    private class Fixture(
        currentInstant: Instant = Instant.parse("2026-07-29T01:00:00Z"),
        private val target: BidNoticeBaseAmountTechnicalStateResumeLockResult? = technicalTarget(),
    ) {
        var resumeCommand: BidNoticeBaseAmountTechnicalStateResumeCommand? = null
        var findCalled = false
        private val port =
            Proxy.newProxyInstance(
                BidNoticeBaseAmountCollectionRecoveryPort::class.java.classLoader,
                arrayOf(BidNoticeBaseAmountCollectionRecoveryPort::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "findResumeTargetForUpdate" -> {
                        findCalled = true
                        target
                    }
                    "resumeTechnicalState" -> {
                        resumeCommand = args.single() as BidNoticeBaseAmountTechnicalStateResumeCommand
                        Unit
                    }
                    else -> error("이 테스트에서 호출하지 않는 복구 포트 메서드입니다. method=${method.name}")
                }
            } as BidNoticeBaseAmountCollectionRecoveryPort
        val service =
            BidNoticeBaseAmountCollectionTargetRecoveryService(
                recoveryPort = port,
                clock = Clock.fixed(currentInstant, ZoneOffset.UTC),
            )
    }

    private fun command(bidNoticeId: Long = BID_NOTICE_ID) =
        BidNoticeBaseAmountCollectionTargetResumeCommand(
            bidNoticeId = bidNoticeId,
            targetType = TARGET_TYPE,
        )

    private fun assertError(
        expected: GlobalErrorCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy(block)
            .isInstanceOf(MateException::class.java)
            .satisfies(
                Consumer { exception ->
                    assertThat((exception as MateException).errorCode).isEqualTo(expected)
                },
            )
    }

    private companion object {
        private const val BID_NOTICE_ID = 71L
        private val TARGET_TYPE = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT

        fun technicalTarget(
            recheckBaseDate: OffsetDateTime? = OffsetDateTime.parse("2026-07-01T10:00:00+09:00"),
            technicalStatus: BidNoticeBaseAmountTechnicalStatus = BidNoticeBaseAmountTechnicalStatus.NEEDS_REVIEW,
            consecutiveFailureCount: Int = 4,
        ) = BidNoticeBaseAmountTechnicalStateResumeLockResult(
            bidNoticeId = BID_NOTICE_ID,
            targetType = TARGET_TYPE,
            recheckBaseDate = recheckBaseDate,
            technicalStatus = technicalStatus,
            consecutiveFailureCount = consecutiveFailureCount,
        )
    }
}
