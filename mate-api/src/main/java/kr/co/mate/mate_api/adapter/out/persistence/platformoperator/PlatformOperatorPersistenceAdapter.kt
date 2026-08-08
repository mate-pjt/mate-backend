package kr.co.mate.mate_api.adapter.out.persistence.platformoperator

import kr.co.mate.mate_api.application.port.out.platformoperator.PlatformOperatorPort
import kr.co.mate.mate_api.application.port.out.platformoperator.command.PlatformOperatorInsertCommand
import kr.co.mate.mate_api.application.port.out.platformoperator.result.PlatformOperatorRecord
import kr.co.mate.mate_api.domain.platformoperator.entity.PlatformOperator
import kr.co.mate.mate_api.generated.jooq.tables.records.PlatformOperatorsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.PLATFORM_OPERATORS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

@Repository
class PlatformOperatorPersistenceAdapter(
    private val dsl: DSLContext,
) : PlatformOperatorPort {
    override fun insert(command: PlatformOperatorInsertCommand): PlatformOperatorRecord {
        val operator =
            PlatformOperator(
                loginId = command.loginId,
                passwordHash = command.passwordHash,
                name = command.name,
            )

        return dsl
            .insertInto(PLATFORM_OPERATORS)
            .set(PLATFORM_OPERATORS.LOGIN_ID, operator.loginId)
            .set(PLATFORM_OPERATORS.PASSWORD_HASH, operator.passwordHash)
            .set(PLATFORM_OPERATORS.NAME, operator.name)
            .set(PLATFORM_OPERATORS.CREATED_AT, command.createdAt)
            .set(PLATFORM_OPERATORS.UPDATED_AT, command.createdAt)
            .returning()
            .fetchOne()
            ?.toPlatformOperatorRecord()
            ?: persistenceError("PlatformOperator 저장 결과를 반환받지 못했습니다. loginId=${operator.loginId}")
    }

    override fun findById(operatorId: Long): PlatformOperatorRecord? {
        if (operatorId <= 0L) {
            return null
        }

        return dsl
            .selectFrom(PLATFORM_OPERATORS)
            .where(PLATFORM_OPERATORS.ID.eq(operatorId))
            .fetchOne()
            ?.toPlatformOperatorRecord()
    }

    override fun findByLoginId(loginId: String): PlatformOperatorRecord? {
        val normalizedLoginId = PlatformOperator.normalizeLoginId(loginId)

        return dsl
            .selectFrom(PLATFORM_OPERATORS)
            .where(PLATFORM_OPERATORS.LOGIN_ID.eq(normalizedLoginId))
            .fetchOne()
            ?.toPlatformOperatorRecord()
    }

    private fun PlatformOperatorsRecord.toPlatformOperatorRecord(): PlatformOperatorRecord =
        PlatformOperatorRecord(
            id = required(id, "저장된 PlatformOperator ID가 없습니다."),
            loginId = required(loginId, "저장된 PlatformOperator 로그인 ID가 없습니다."),
            passwordHash = required(passwordHash, "저장된 PlatformOperator 비밀번호 해시가 없습니다."),
            name = required(name, "저장된 PlatformOperator 이름이 없습니다."),
            createdAt = required(createdAt, "저장된 PlatformOperator 생성 시각이 없습니다."),
            updatedAt = required(updatedAt, "저장된 PlatformOperator 수정 시각이 없습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
