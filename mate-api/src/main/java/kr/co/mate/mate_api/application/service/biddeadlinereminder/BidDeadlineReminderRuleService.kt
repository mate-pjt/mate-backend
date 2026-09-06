package kr.co.mate.mate_api.application.service.biddeadlinereminder

import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderActor
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRuleResult
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRuleUseCase
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.CreateBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.DeleteBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.UpdateBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderRulePort
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderRuleReadModel
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.SaveBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderInterval
import kr.co.mate.mate_api.global.exception.BidDeadlineReminderErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 공통 규칙의 입력 검증, 행 잠금과 Clock 시각을 짧은 transaction으로 조정한다. */
@Service
@Transactional(readOnly = true)
class BidDeadlineReminderRuleService(
    private val rules: BidDeadlineReminderRulePort,
    private val clock: Clock,
) : BidDeadlineReminderRuleUseCase {
    override fun list(): List<BidDeadlineReminderRuleResult> = rules.findActive().map { it.toResult() }

    @Transactional
    override fun create(command: CreateBidDeadlineReminderRuleCommand): BidDeadlineReminderRuleResult {
        validateActor(command.actor)
        val interval = BidDeadlineReminderInterval.of(command.value, command.unit)
        // 유효한 새 간격만 현재 시각부터 적용하고 DB가 확정한 값을 응답한다.
        val now = OffsetDateTime.now(clock)
        return rules.insert(SaveBidDeadlineReminderRuleCommand(interval, now, now, command.actor)).toResult()
    }

    @Transactional
    override fun update(command: UpdateBidDeadlineReminderRuleCommand): BidDeadlineReminderRuleResult {
        validateMutation(command.ruleId, command.expectedRevision, command.actor)
        val current = rules.lockById(command.ruleId)?.takeIf { it.deletedAt == null } ?: notFound()
        // 같은 표시의 재저장도 오래된 버전을 승인하지 않도록 잠금 후 버전을 먼저 확인한다.
        requireRevision(current, command.expectedRevision)
        val interval = BidDeadlineReminderInterval.of(command.value, command.unit)
        if (current.interval.value == interval.value && current.interval.unit == interval.unit) return current.toResult()

        // 대기한 시간을 새 간격의 과거 적용 구간으로 만들지 않도록 잠금 뒤 Clock을 읽는다.
        val now = OffsetDateTime.now(clock)
        val effectiveFrom = if (current.interval.offsetMinutes == interval.offsetMinutes) current.effectiveFrom else now
        return rules.update(current.id, SaveBidDeadlineReminderRuleCommand(interval, effectiveFrom, now, command.actor)).toResult()
    }

    @Transactional
    override fun delete(command: DeleteBidDeadlineReminderRuleCommand) {
        validateMutation(command.ruleId, command.expectedRevision, command.actor)
        val current = rules.lockById(command.ruleId) ?: notFound()
        // 삭제가 이미 끝났다면 재시도를 성공시키되 최초 삭제 시각·버전은 보존한다.
        if (current.deletedAt != null) return
        requireRevision(current, command.expectedRevision)
        rules.softDelete(current.id, OffsetDateTime.now(clock), command.actor)
    }

    /** HTTP 밖의 호출에서도 식별자·버전·인증 주체의 일반 입력 계약을 확인한다. */
    private fun validateMutation(
        ruleId: Long,
        revision: Long,
        actor: BidDeadlineReminderActor,
    ) {
        if (ruleId <= 0 || revision <= 0) invalidInput()
        validateActor(actor)
    }

    /** 내부 token 인증에는 관리자 계정 ID가 없으므로 null은 허용하고 가짜 ID는 만들지 않는다. */
    private fun validateActor(actor: BidDeadlineReminderActor) {
        if (actor.principal.isBlank() || actor.principal.length > 255 || (actor.operatorId != null && actor.operatorId <= 0)) invalidInput()
    }

    /** 잠금으로 읽은 버전과 관리자가 본 버전이 같아야 다른 관리자의 변경을 덮어쓰지 않는다. */
    private fun requireRevision(
        current: BidDeadlineReminderRuleReadModel,
        expected: Long,
    ) {
        if (current.revision != expected) throw MateException(BidDeadlineReminderErrorCode.REVISION_CONFLICT)
    }

    private fun BidDeadlineReminderRuleReadModel.toResult() =
        BidDeadlineReminderRuleResult(
            id,
            interval.value,
            interval.unit,
            interval.offsetMinutes,
            effectiveFrom,
            revision,
            createdAt,
            updatedAt,
        )

    private fun notFound(): Nothing = throw MateException(BidDeadlineReminderErrorCode.RULE_NOT_FOUND)

    private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
}
