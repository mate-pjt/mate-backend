package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderActor
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderRulePort
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderRuleReadModel
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.SaveBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderInterval
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderUnit
import kr.co.mate.mate_api.generated.jooq.tables.records.BidDeadlineReminderRulesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_DEADLINE_REMINDER_RULES
import kr.co.mate.mate_api.global.exception.BidDeadlineReminderErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.postgresql.util.PSQLException
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 규칙의 SQL·행 잠금과 활성 환산 간격의 unique 충돌 처리를 소유한다. */
@Repository
class BidDeadlineReminderRulePersistenceAdapter(
    private val dsl: DSLContext,
) : BidDeadlineReminderRulePort {
    override fun findActive(): List<BidDeadlineReminderRuleReadModel> =
        dsl
            .selectFrom(BID_DEADLINE_REMINDER_RULES)
            .where(BID_DEADLINE_REMINDER_RULES.DELETED_AT.isNull)
            .orderBy(BID_DEADLINE_REMINDER_RULES.OFFSET_MINUTES.desc(), BID_DEADLINE_REMINDER_RULES.ID.asc())
            .fetch { it.toReadModel() }

    override fun lockById(ruleId: Long): BidDeadlineReminderRuleReadModel? =
        // 삭제 행도 읽어 삭제 재시도와 존재하지 않는 ID를 구별하고, 수정과 전달의 규칙 읽기를 직렬화한다.
        dsl
            .selectFrom(BID_DEADLINE_REMINDER_RULES)
            .where(BID_DEADLINE_REMINDER_RULES.ID.eq(ruleId))
            .forUpdate()
            .fetchOne()
            ?.toReadModel()

    override fun insert(command: SaveBidDeadlineReminderRuleCommand): BidDeadlineReminderRuleReadModel =
        translateDuplicate {
            dsl
                .insertInto(BID_DEADLINE_REMINDER_RULES)
                .set(BID_DEADLINE_REMINDER_RULES.INTERVAL_VALUE, command.interval.value)
                .set(BID_DEADLINE_REMINDER_RULES.INTERVAL_UNIT, command.interval.unit.name)
                .set(BID_DEADLINE_REMINDER_RULES.OFFSET_MINUTES, command.interval.offsetMinutes)
                .set(BID_DEADLINE_REMINDER_RULES.EFFECTIVE_FROM, command.effectiveFrom)
                .set(BID_DEADLINE_REMINDER_RULES.REVISION, 1L)
                .set(BID_DEADLINE_REMINDER_RULES.CREATED_AT, command.now)
                .set(BID_DEADLINE_REMINDER_RULES.UPDATED_AT, command.now)
                .set(BID_DEADLINE_REMINDER_RULES.CREATED_BY_PRINCIPAL, command.actor.principal)
                .set(BID_DEADLINE_REMINDER_RULES.CREATED_BY_OPERATOR_ID, command.actor.operatorId)
                .set(BID_DEADLINE_REMINDER_RULES.UPDATED_BY_PRINCIPAL, command.actor.principal)
                .set(BID_DEADLINE_REMINDER_RULES.UPDATED_BY_OPERATOR_ID, command.actor.operatorId)
                .returning()
                .fetchSingle()
                .toReadModel()
        }

    override fun update(
        ruleId: Long,
        command: SaveBidDeadlineReminderRuleCommand,
    ): BidDeadlineReminderRuleReadModel =
        translateDuplicate {
            dsl
                .update(BID_DEADLINE_REMINDER_RULES)
                .set(BID_DEADLINE_REMINDER_RULES.INTERVAL_VALUE, command.interval.value)
                .set(BID_DEADLINE_REMINDER_RULES.INTERVAL_UNIT, command.interval.unit.name)
                .set(BID_DEADLINE_REMINDER_RULES.OFFSET_MINUTES, command.interval.offsetMinutes)
                .set(BID_DEADLINE_REMINDER_RULES.EFFECTIVE_FROM, command.effectiveFrom)
                .set(BID_DEADLINE_REMINDER_RULES.REVISION, BID_DEADLINE_REMINDER_RULES.REVISION.plus(1L))
                .set(BID_DEADLINE_REMINDER_RULES.UPDATED_AT, command.now)
                .set(BID_DEADLINE_REMINDER_RULES.UPDATED_BY_PRINCIPAL, command.actor.principal)
                .set(BID_DEADLINE_REMINDER_RULES.UPDATED_BY_OPERATOR_ID, command.actor.operatorId)
                .where(BID_DEADLINE_REMINDER_RULES.ID.eq(ruleId))
                .and(BID_DEADLINE_REMINDER_RULES.DELETED_AT.isNull)
                .returning()
                .fetchSingle()
                .toReadModel()
        }

    override fun softDelete(
        ruleId: Long,
        now: OffsetDateTime,
        actor: BidDeadlineReminderActor,
    ) {
        val changed =
            dsl
                .update(BID_DEADLINE_REMINDER_RULES)
                .set(BID_DEADLINE_REMINDER_RULES.DELETED_AT, now)
                .set(BID_DEADLINE_REMINDER_RULES.UPDATED_AT, now)
                .set(BID_DEADLINE_REMINDER_RULES.REVISION, BID_DEADLINE_REMINDER_RULES.REVISION.plus(1L))
                .set(BID_DEADLINE_REMINDER_RULES.UPDATED_BY_PRINCIPAL, actor.principal)
                .set(BID_DEADLINE_REMINDER_RULES.UPDATED_BY_OPERATOR_ID, actor.operatorId)
                .where(BID_DEADLINE_REMINDER_RULES.ID.eq(ruleId))
                .and(BID_DEADLINE_REMINDER_RULES.DELETED_AT.isNull)
                .execute()
        check(changed == 1) { "잠근 마감 알림 규칙을 삭제 표시하지 못했습니다." }
    }

    /** 오직 지정한 partial unique의 23505만 업무 중복으로 변환한다. transaction은 예외로 종료해 rollback한다. */
    private fun <T> translateDuplicate(action: () -> T): T =
        try {
            action()
        } catch (exception: DataAccessException) {
            val postgres = generateSequence<Throwable>(exception) { it.cause }.filterIsInstance<PSQLException>().firstOrNull()
            if (postgres?.sqlState == "23505" && postgres.serverErrorMessage?.constraint == "uq_bdr_rule_active_offset") {
                throw MateException(BidDeadlineReminderErrorCode.DUPLICATE_INTERVAL)
            }
            throw exception
        }

    /** DB의 microsecond 시각을 그대로 반환해 응답과 이후 변경의 기준이 같은 정밀도를 사용하게 한다. */
    private fun BidDeadlineReminderRulesRecord.toReadModel(): BidDeadlineReminderRuleReadModel =
        BidDeadlineReminderRuleReadModel(
            id = requireNotNull(id),
            interval =
                BidDeadlineReminderInterval.of(
                    requireNotNull(intervalValue).toLong(),
                    BidDeadlineReminderUnit.valueOf(requireNotNull(intervalUnit)),
                ),
            effectiveFrom = requireNotNull(effectiveFrom),
            revision = requireNotNull(revision),
            createdAt = requireNotNull(createdAt),
            updatedAt = requireNotNull(updatedAt),
            deletedAt = deletedAt,
        )
}
