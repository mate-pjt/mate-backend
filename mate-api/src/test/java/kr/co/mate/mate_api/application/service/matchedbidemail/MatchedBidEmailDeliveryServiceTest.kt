package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailAttempt
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailClaim
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailPort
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
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

class MatchedBidEmailDeliveryServiceTest {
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
