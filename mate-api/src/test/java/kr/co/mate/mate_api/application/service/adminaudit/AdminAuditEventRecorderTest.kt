package kr.co.mate.mate_api.application.service.adminaudit

import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditAction
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditCommandContext
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventAppendCommand
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventAppendPort
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventAppendResult
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventReadModel
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditFailureReason
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditTargetType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

class AdminAuditEventRecorderTest {
    private val port = InMemoryAppendPort()
    private val recorder = AdminAuditEventRecorder(port, AdminAuditEventSafePolicy())

    @Test
    @DisplayName("같은 ACCEPTED 감사 이벤트 재기록은 기존 이벤트로 멱등 수렴한다")
    fun recordAccepted_sameCommand_returnsExistingEvent() {
        val first = recorder.recordAccepted(CONTEXT, NOW)
        val duplicate = recorder.recordAccepted(CONTEXT, NOW.plusSeconds(1))

        assertThat(duplicate).isEqualTo(first)
        assertThat(port.events).hasSize(1)
        assertThat(first.safeSummary).isEqualTo("기초금액 수동 재수집 요청이 접수되었습니다.")
        assertThat(first.errorCode).isNull()
    }

    @Test
    @DisplayName("ACCEPTED가 없는 terminal 감사 이벤트는 C006으로 거부한다")
    fun recordTerminal_withoutAccepted_rejectsInconsistentHistory() {
        assertThatThrownBy {
            recorder.recordTerminal(CONTEXT, AdminAuditResult.COMPLETED, null, NOW)
        }.isInstanceOfSatisfying(MateException::class.java) { exception ->
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    @DisplayName("같은 command의 반대 terminal 결과는 C006으로 거부한다")
    fun recordTerminal_conflictingResult_rejectsConflict() {
        recorder.recordAccepted(CONTEXT, NOW)
        recorder.recordTerminal(CONTEXT, AdminAuditResult.COMPLETED, null, NOW.plusSeconds(1))

        assertThatThrownBy {
            recorder.recordTerminal(
                CONTEXT,
                AdminAuditResult.FAILED,
                AdminAuditFailureReason.COLLECTION_RESULT_FAILED,
                NOW.plusSeconds(2),
            )
        }.isInstanceOfSatisfying(MateException::class.java) { exception ->
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
        assertThat(port.events).hasSize(2)
    }

    @Test
    @DisplayName("같은 command의 같은 terminal 결과 재기록은 기존 event로 멱등 수렴한다")
    fun recordTerminal_sameResult_returnsExistingEvent() {
        recorder.recordAccepted(CONTEXT, NOW)
        val first = recorder.recordTerminal(CONTEXT, AdminAuditResult.COMPLETED, null, NOW.plusSeconds(1))

        val duplicate = recorder.recordTerminal(CONTEXT, AdminAuditResult.COMPLETED, null, NOW.plusSeconds(2))

        assertThat(duplicate).isEqualTo(first)
        assertThat(port.events).hasSize(2)
    }

    private class InMemoryAppendPort : AdminAuditEventAppendPort {
        val events = mutableListOf<AdminAuditEventReadModel>()

        override fun findAcceptedForUpdate(
            action: AdminAuditAction,
            commandId: UUID,
        ): AdminAuditEventReadModel? =
            events.singleOrNull {
                it.action == action && it.commandId == commandId && it.result == AdminAuditResult.ACCEPTED
            }

        override fun append(command: AdminAuditEventAppendCommand): AdminAuditEventAppendResult {
            val existing =
                events.singleOrNull {
                    it.action == command.action &&
                        it.commandId == command.commandId &&
                        samePhase(it.result, command.result)
                }
            if (existing != null) return AdminAuditEventAppendResult(existing, duplicate = true)

            val event =
                AdminAuditEventReadModel(
                    id = events.size.toLong() + 1,
                    action = command.action,
                    commandId = command.commandId,
                    targetType = command.targetType,
                    targetId = command.targetId,
                    actorPrincipal = command.actorPrincipal,
                    actorOperatorId = command.actorOperatorId,
                    result = command.result,
                    safeSummary = command.safeSummary,
                    errorCode = command.errorCode,
                    occurredAt = command.occurredAt,
                )
            events += event
            return AdminAuditEventAppendResult(event, duplicate = false)
        }

        private fun samePhase(
            left: AdminAuditResult,
            right: AdminAuditResult,
        ): Boolean =
            (left == AdminAuditResult.ACCEPTED && right == AdminAuditResult.ACCEPTED) ||
                (left != AdminAuditResult.ACCEPTED && right != AdminAuditResult.ACCEPTED)
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T10:00:00+09:00")
        val CONTEXT =
            AdminAuditCommandContext(
                action = AdminAuditAction.RECOLLECT_BASE_AMOUNT,
                commandId = UUID.fromString("18bd1ba2-3c6a-4a65-a4ce-c665f3179f56"),
                targetType = AdminAuditTargetType.BID_NOTICE,
                targetId = 17L,
                actorPrincipal = "internal-api",
                actorOperatorId = null,
            )
    }
}
