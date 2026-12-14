package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.adapter.out.mail.matchedbidemail.MatchedBidEmailMailAdapter
import kr.co.mate.mate_api.adapter.out.mail.matchedbidemail.MatchedBidEmailRenderer
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionOutcome
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionReason
import kr.co.mate.mate_api.adapter.out.mail.transport.MailSubmissionResult
import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailAttempt
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailClaim
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailReason
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailResult
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailJobStatus
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailRetryDecision
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

class MatchedBidEmailDeliveryServiceTest {
    @ParameterizedTest
    @CsvSource(
        value = [
            "ACCEPTED,1,SENT,0",
            "SES_THROTTLED,1,RETRY_WAIT,30",
            "SES_THROTTLED,2,RETRY_WAIT,120",
            "SES_THROTTLED,3,FAILED,0",
            "SES_INPUT_REJECTED,1,FAILED,0",
            "SES_ACCESS_DENIED,1,FAILED,0",
            "SES_CONFIGURATION_REJECTED,1,FAILED,0",
            "SES_SENDING_DISABLED,1,FAILED,0",
            "SES_LIMIT_EXCEEDED,1,FAILED,0",
            "SES_RESULT_UNKNOWN,1,UNKNOWN,0",
        ],
        nullValues = ["ACCEPTED"],
    )
    @DisplayName("실제 맞춤 공고 Adapter의 SES 결과는 기존 재시도 상태·시간으로 저장되고 같은 실행에서 다시 제출되지 않는다")
    fun deliver_sesResult_preservesRetryDecisionWithoutResubmission(
        reason: MailSubmissionReason?,
        attemptNo: Int,
        status: MatchedBidEmailJobStatus,
        delaySeconds: Long,
    ) {
        val window = MatchedBidEmailWindow(LocalDate.parse("2026-09-29"))
        val now = window.end.plusSeconds(60)
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val stages = mock(MatchedBidEmailDeliveryTransactionService::class.java)
        val limits =
            MatchedBidEmailDeliveryLimits(
                2,
                0,
                now.plusSeconds(60),
                MatchedBidEmailDatabaseLimits(Duration.ofSeconds(2), Duration.ofMillis(150)),
                Duration.ofSeconds(60),
                Duration.ofMinutes(2),
                MatchedBidEmailOrigin("https://example.com"),
                Email.of("sender@example.com"),
                5L * 1024 * 1024,
            )
        val claim = MatchedBidEmailClaim(1, 1, UUID.randomUUID(), now.plusSeconds(60), attemptNo - 1, window)
        val payload =
            MatchedBidEmailPayload(
                Email.of("recipient@example.com"),
                limits.from,
                limits.origin,
                listOf(
                    MatchedBidEmailCard(
                        1,
                        "저장 공고",
                        BidType.CONSTRUCTION,
                        null,
                        null,
                        null,
                        listOf(MatchedBidEmailClassification(null, null)),
                    ),
                ),
                window.deliveryDate,
            )
        val attempt = MatchedBidEmailAttempt(1, attemptNo, claim.token, window, payload)
        val outcome = reason?.outcome ?: MailSubmissionOutcome.ACCEPTED
        val expectedResult =
            MatchedBidEmailMailResult(
                MatchedBidEmailSendOutcome.valueOf(outcome.name),
                reason?.let { MatchedBidEmailMailReason.valueOf(it.name) },
            )
        val decision = MatchedBidEmailRetryDecision(status, if (delaySeconds == 0L) null else now.plusSeconds(delaySeconds))
        `when`(stages.claim(limits, emptySet())).thenReturn(claim)
        `when`(stages.claim(limits, setOf(claim.jobId))).thenReturn(null)
        `when`(stages.begin(claim, limits)).thenReturn(attempt)
        `when`(stages.finish(attempt, expectedResult, decision, now, limits.database)).thenReturn(true)
        var submissions = 0
        val adapter =
            MatchedBidEmailMailAdapter(
                MailTransport {
                    submissions++
                    MailSubmissionResult(outcome, reason)
                },
                MatchedBidEmailRenderer(),
                MimeMailComposer(clock),
            )

        val result = MatchedBidEmailDeliveryService(stages, adapter, clock).deliver(limits)

        assertThat(submissions).isEqualTo(1)
        assertThat(result.started).isEqualTo(1)
        assertThat(result.recorded).isEqualTo(1)
        assertThat(result.failed).isZero()
        verify(stages).finish(attempt, expectedResult, decision, now, limits.database)
    }

    @Test
    fun `begin 반환 직후 회차와 예산이 지나도 확정한 호출은 한번 수행하고 완료 저장만 3회 제한한다`() {
        val window = MatchedBidEmailWindow(LocalDate.parse("2026-09-06"))
        val now = window.expiresAt.minusSeconds(1)
        val current = AtomicReference(now)
        val clock = mock(Clock::class.java)
        `when`(clock.instant()).thenAnswer { current.get() }
        val stages = mock(MatchedBidEmailDeliveryTransactionService::class.java)
        val mail = mock(MatchedBidEmailMailPort::class.java)
        val db = MatchedBidEmailDatabaseLimits(Duration.ofSeconds(2), Duration.ofMillis(150))
        val limits =
            MatchedBidEmailDeliveryLimits(
                10,
                10,
                window.expiresAt,
                db,
                Duration.ofSeconds(60),
                Duration.ofMinutes(2),
                MatchedBidEmailOrigin("https://example.com"),
                Email.of("sender@example.com"),
                5L * 1024 * 1024,
            )
        val claim = MatchedBidEmailClaim(1, 1, UUID.randomUUID(), now.plusSeconds(60), 0, window)
        val payload =
            MatchedBidEmailPayload(
                Email.of("recipient@example.com"),
                limits.from,
                limits.origin,
                listOf(
                    MatchedBidEmailCard(
                        1,
                        "저장 공고",
                        BidType.CONSTRUCTION,
                        null,
                        null,
                        null,
                        listOf(MatchedBidEmailClassification(null, null)),
                    ),
                ),
                window.deliveryDate,
            )
        val attempt = MatchedBidEmailAttempt(1, 1, claim.token, window, payload)
        val accepted = MatchedBidEmailMailResult(MatchedBidEmailSendOutcome.ACCEPTED)
        `when`(stages.claim(limits, emptySet())).thenReturn(claim)
        `when`(stages.begin(claim, limits)).thenAnswer {
            current.set(window.expiresAt)
            attempt
        }
        `when`(mail.send(payload, limits.maxMimeBytes)).thenAnswer {
            assertThat(clock.instant()).isEqualTo(window.expiresAt)
            accepted
        }
        val decision = MatchedBidEmailRetryDecision(MatchedBidEmailJobStatus.SENT)
        `when`(stages.finish(attempt, accepted, decision, window.expiresAt, db)).thenThrow(IllegalStateException("isolated store failure"))
        val result = MatchedBidEmailDeliveryService(stages, mail, clock).deliver(limits)
        assertThat(result.started).isEqualTo(1)
        assertThat(result.recorded).isZero()
        assertThat(result.failed).isEqualTo(1)
        verify(mail, times(1)).send(payload, limits.maxMimeBytes)
        verify(stages, times(3)).finish(attempt, accepted, decision, window.expiresAt, db)
    }
}
