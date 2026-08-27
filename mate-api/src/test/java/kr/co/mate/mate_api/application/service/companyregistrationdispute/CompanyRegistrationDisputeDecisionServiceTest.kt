package kr.co.mate.mate_api.application.service.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionCommand
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistencePort
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class CompanyRegistrationDisputeDecisionServiceTest {
    @Test
    fun `입력 문자열을 정규화하고 stable digest와 operator ID를 persistence에 전달한다`() {
        var captured: CompanyRegistrationDisputeDecisionPersistenceCommand? = null
        val service =
            CompanyRegistrationDisputeDecisionService(
                CompanyRegistrationDisputeDecisionPersistencePort { command ->
                    captured = command
                    CompanyRegistrationDisputeDecisionPersistenceOutcome.Success(
                        command.caseId,
                        CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                        command.decision,
                        4,
                        CompanyMergeCaseStatus.CLEANUP_PENDING,
                        command.decidedAt,
                        false,
                    )
                },
                CLOCK,
            )

        val result =
            service.decide(
                command(decisionReason = "  운영 판정  ", userResponse = "  사용자 안내  "),
            )

        assertThat(captured?.decisionReason).isEqualTo("운영 판정")
        assertThat(captured?.userResponse).isEqualTo("사용자 안내")
        assertThat(captured?.actorPrincipal).isEqualTo("admin:17")
        assertThat(captured?.actorOperatorId).isEqualTo(17)
        assertThat(captured?.requestDigest).matches("[0-9a-f]{64}")
        assertThat(captured?.decidedAt).isEqualTo(NOW)
        assertThat(result.revision).isEqualTo(4)
        assertThat(result.replayed).isFalse()
    }

    @Test
    fun `idempotency conflict는 운영 판정 전용 공개 오류로 변환한다`() {
        val service =
            CompanyRegistrationDisputeDecisionService(
                CompanyRegistrationDisputeDecisionPersistencePort {
                    CompanyRegistrationDisputeDecisionPersistenceOutcome.IdempotencyConflict
                },
                CLOCK,
            )

        val error = assertThrows<MateException> { service.decide(command()) }

        assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.DISPUTE_DECISION_REQUEST_CONFLICT)
    }

    @Test
    fun `제어문자나 잘못된 operator ID는 persistence 호출 전에 거부한다`() {
        var called = false
        val service =
            CompanyRegistrationDisputeDecisionService(
                CompanyRegistrationDisputeDecisionPersistencePort {
                    called = true
                    CompanyRegistrationDisputeDecisionPersistenceOutcome.StateConflict
                },
                CLOCK,
            )

        assertThrows<MateException> { service.decide(command(decisionReason = "잘못된\n사유")) }
        assertThrows<MateException> { service.decide(command().copy(actorOperatorId = 0)) }

        assertThat(called).isFalse()
    }

    private fun command(
        decisionReason: String = "운영 판정",
        userResponse: String = "사용자 안내",
    ) = CompanyRegistrationDisputeDecisionCommand(
        7,
        3,
        UUID.fromString("00000000-0000-0000-0000-000000000017"),
        CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY,
        decisionReason,
        userResponse,
        "admin:17",
        17,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-27T10:00:00+09:00")
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), ZoneOffset.ofHours(9))
    }
}
