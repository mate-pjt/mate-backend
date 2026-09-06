package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.input.matchedbidemail.DeliverMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryResult
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailPreparationResult
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailProcessLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailProcessResult
import kr.co.mate.mate_api.application.port.input.matchedbidemail.PrepareMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailCommand
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailPort
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference

class MatchedBidEmailProcessServiceTest {
    private val start = Instant.parse("2026-09-06T00:00:00Z")
    private val current = AtomicReference(start)
    private val clock = mock(Clock::class.java).also { `when`(it.instant()).thenAnswer { current.get() } }
    private val command =
        ProcessMatchedBidEmailCommand(
            MatchedBidEmailProcessLimits(),
            MatchedBidEmailOrigin("https://example.com"),
            Email.of("sender@example.com"),
        )

    @Test
    fun `기존 전달 준비 잔여 전달은 하나의 deadline과 발송 정리 한도를 공유한다`() {
        val order = mutableListOf<String>()
        val inputs = mutableListOf<MatchedBidEmailDeliveryLimits>()
        val delivery =
            object : DeliverMatchedBidEmailUseCase {
                override fun deliver(limits: MatchedBidEmailDeliveryLimits): MatchedBidEmailDeliveryResult {
                    order.add("delivery")
                    inputs.add(limits)
                    return if (inputs.size == 1) MatchedBidEmailDeliveryResult(3, 2, 1, 25) else MatchedBidEmailDeliveryResult(2, 2, 0, 0)
                }
            }
        val preparation =
            PrepareMatchedBidEmailUseCase {
                order.add("prepare")
                assertThat(it.deadline).isEqualTo(start.plusSeconds(30))
                assertThat(it.candidateChunkSize).isEqualTo(100)
                current.set(start.plusSeconds(20))
                MatchedBidEmailPreparationResult(1, 4, 1, 1)
            }
        val result = MatchedBidEmailProcessService(delivery, preparation, clock).process(command)
        assertThat(order).containsExactly("delivery", "prepare", "delivery")
        assertThat(inputs.map { it.deadline }).containsOnly(start.plusSeconds(30))
        assertThat(inputs.map { it.deliveryCount }).containsExactly(10, 7)
        assertThat(inputs.map { it.cleanupCount }).containsExactly(25, 0)
        assertThat(result).isEqualTo(MatchedBidEmailProcessResult(4, 1, 1, 5, 4, 1, 25, 0, false))
    }

    @Test
    fun `준비 전체 실패도 남은 시간의 READY 전달 기회를 없애지 않는다`() {
        var calls = 0
        val delivery =
            object : DeliverMatchedBidEmailUseCase {
                override fun deliver(limits: MatchedBidEmailDeliveryLimits): MatchedBidEmailDeliveryResult {
                    calls++
                    assertThat(limits.cleanupCount).isEqualTo(if (calls == 1) 25 else 23)
                    return MatchedBidEmailDeliveryResult(1, 1, 0, 2)
                }
            }
        val result =
            MatchedBidEmailProcessService(
                delivery,
                PrepareMatchedBidEmailUseCase {
                    error("private fixture failure")
                },
                clock,
            ).process(command)
        assertThat(calls).isEqualTo(2)
        assertThat(result.stageFailed).isEqualTo(1)
        assertThat(result.started).isEqualTo(2)
    }

    @Test
    fun `느린 준비가 공유 예산을 쓰면 첫 전달은 유지하고 두번째 전달은 시작하지 않는다`() {
        var calls = 0
        val delivery =
            object : DeliverMatchedBidEmailUseCase {
                override fun deliver(limits: MatchedBidEmailDeliveryLimits): MatchedBidEmailDeliveryResult {
                    calls++
                    return MatchedBidEmailDeliveryResult(1, 1, 0, 0)
                }
            }
        val preparation =
            PrepareMatchedBidEmailUseCase {
                current.set(it.deadline)
                MatchedBidEmailPreparationResult(1, 0, 0, 0)
            }
        val result = MatchedBidEmailProcessService(delivery, preparation, clock).process(command)
        assertThat(calls).isEqualTo(1)
        assertThat(result.started).isEqualTo(1)
        assertThat(result.budgetExhausted).isTrue()
    }

    @Test
    fun `첫 전달에서 발송수 전부 사용하면 같은 실행에 추가 전달하지 않는다`() {
        var calls = 0
        val delivery =
            object : DeliverMatchedBidEmailUseCase {
                override fun deliver(limits: MatchedBidEmailDeliveryLimits): MatchedBidEmailDeliveryResult {
                    calls++
                    return MatchedBidEmailDeliveryResult(10, 10, 0, 0)
                }
            }
        val result =
            MatchedBidEmailProcessService(
                delivery,
                PrepareMatchedBidEmailUseCase {
                    MatchedBidEmailPreparationResult(1, 1, 0, 0)
                },
                clock,
            ).process(command)
        assertThat(calls).isEqualTo(1)
        assertThat(result.started).isEqualTo(10)
    }

    @Test
    fun `전달 전체 실패로 사용량을 모르면 추가 전달로 상한을 초과하지 않는다`() {
        var calls = 0
        val delivery =
            object : DeliverMatchedBidEmailUseCase {
                override fun deliver(limits: MatchedBidEmailDeliveryLimits): MatchedBidEmailDeliveryResult {
                    calls++
                    error("isolated failure")
                }
            }
        val result =
            MatchedBidEmailProcessService(
                delivery,
                PrepareMatchedBidEmailUseCase {
                    MatchedBidEmailPreparationResult(1, 1, 0, 0)
                },
                clock,
            ).process(command)
        assertThat(calls).isEqualTo(1)
        assertThat(result.stageFailed).isEqualTo(1)
    }

    @Test
    fun `cleanup 0이면 정리 transaction service를 호출하지 않는다`() {
        val stages = mock(MatchedBidEmailDeliveryTransactionService::class.java)
        val mail = mock(MatchedBidEmailMailPort::class.java)
        val limits =
            MatchedBidEmailDeliveryLimits(
                1,
                0,
                start.plusSeconds(30),
                MatchedBidEmailDatabaseLimits(Duration.ofSeconds(2), Duration.ofMillis(150)),
                Duration.ofMinutes(1),
                Duration.ofMinutes(2),
                command.origin,
                command.from,
                5242880,
            )
        val result = MatchedBidEmailDeliveryService(stages, mail, Clock.fixed(start, ZoneOffset.UTC)).deliver(limits)
        verify(stages, never()).cleanup(limits)
        verify(stages).claim(limits, emptySet())
        assertThat(result.cleaned).isZero()
    }
}
