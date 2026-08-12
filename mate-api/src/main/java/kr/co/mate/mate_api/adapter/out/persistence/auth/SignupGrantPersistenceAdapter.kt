package kr.co.mate.mate_api.adapter.out.persistence.auth

import kr.co.mate.mate_api.application.port.out.auth.SignupGrantPort
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.SignupGrantRecord
import kr.co.mate.mate_api.domain.auth.entity.SignupGrant
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.generated.jooq.tables.records.SignupGrantsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.SIGNUP_GRANTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** 가입 권한을 저장하고 소비·무효화 전이를 위한 잠금 조회를 제공한다. */
@Repository
class SignupGrantPersistenceAdapter(
    private val dsl: DSLContext,
) : SignupGrantPort {
    /** 토큰이 사용 가능한지, 가입에 사용됐는지, 새 인증으로 폐기됐는지가 서로 섞이지 않도록 검증해 저장한다. */
    override fun insert(command: SignupGrantInsertCommand): SignupGrantRecord {
        validate(command)
        return dsl
            .insertInto(SIGNUP_GRANTS)
            .set(SIGNUP_GRANTS.ID, command.id)
            .set(SIGNUP_GRANTS.VERIFICATION_CHALLENGE_ID, command.verificationChallengeId)
            .set(SIGNUP_GRANTS.EMAIL, command.email.value)
            .set(SIGNUP_GRANTS.TOKEN_DIGEST, command.tokenDigest)
            .set(SIGNUP_GRANTS.ISSUED_AT, command.issuedAt)
            .set(SIGNUP_GRANTS.EXPIRES_AT, command.expiresAt)
            .set(SIGNUP_GRANTS.CONSUMED_AT, command.consumedAt)
            .set(SIGNUP_GRANTS.INVALIDATED_AT, command.invalidatedAt)
            .set(SIGNUP_GRANTS.CREATED_AT, command.createdAt)
            .set(SIGNUP_GRANTS.UPDATED_AT, command.createdAt)
            .returning()
            .fetchOne()
            ?.toResult()
            ?: persistenceError("가입 권한 저장 결과가 없습니다. id=${command.id}")
    }

    /** 상태를 변경하지 않는 사용처에서 가입 권한을 ID로 읽는다. */
    override fun findById(grantId: UUID): SignupGrantRecord? =
        dsl
            .selectFrom(SIGNUP_GRANTS)
            .where(SIGNUP_GRANTS.ID.eq(grantId))
            .fetchOne()
            ?.toResult()

    /** 비밀번호 hash 전에 잠금을 잡지 않고 가입 권한의 상태와 만료를 빠르게 예비 확인한다. */
    override fun findByTokenDigest(tokenDigest: String): SignupGrantRecord? =
        dsl
            .selectFrom(SIGNUP_GRANTS)
            .where(SIGNUP_GRANTS.TOKEN_DIGEST.eq(tokenDigest))
            .fetchOne()
            ?.toResult()

    /** 가입 권한의 사용 또는 폐기 처리가 끝날 때까지 다른 변경을 막도록 대상 행을 잠가 읽는다. */
    override fun findByIdForUpdate(grantId: UUID): SignupGrantRecord? =
        dsl
            .selectFrom(SIGNUP_GRANTS)
            .where(SIGNUP_GRANTS.ID.eq(grantId))
            .forUpdate()
            .fetchOne()
            ?.toResult()

    /** 가입 처리 중 같은 토큰이 중복 사용되지 않도록 토큰 검증값에 해당하는 가입 권한을 잠가 읽는다. */
    override fun findByTokenDigestForUpdate(tokenDigest: String): SignupGrantRecord? =
        dsl
            .selectFrom(SIGNUP_GRANTS)
            .where(SIGNUP_GRANTS.TOKEN_DIGEST.eq(tokenDigest))
            .forUpdate()
            .fetchOne()
            ?.toResult()

    /** 같은 이메일에서 인증번호 확인이 동시에 성공해도 활성 가입 권한이 하나만 남도록 기존 권한을 잠근다. */
    override fun findActiveByEmailForUpdate(email: Email): SignupGrantRecord? =
        dsl
            .selectFrom(SIGNUP_GRANTS)
            .where(SIGNUP_GRANTS.EMAIL.eq(email.value))
            .and(SIGNUP_GRANTS.TOKEN_DIGEST.isNotNull)
            .and(SIGNUP_GRANTS.CONSUMED_AT.isNull)
            .and(SIGNUP_GRANTS.INVALIDATED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?.toResult()

    /** 가입에 사용됐거나 새 인증으로 폐기됐다는 상태를 정확히 한 행에 반영한다. */
    override fun update(command: SignupGrantUpdateCommand): Boolean {
        val affected =
            dsl
                .update(SIGNUP_GRANTS)
                .set(SIGNUP_GRANTS.TOKEN_DIGEST, command.tokenDigest)
                .set(SIGNUP_GRANTS.CONSUMED_AT, command.consumedAt)
                .set(SIGNUP_GRANTS.INVALIDATED_AT, command.invalidatedAt)
                .set(SIGNUP_GRANTS.UPDATED_AT, command.updatedAt)
                .where(SIGNUP_GRANTS.ID.eq(command.id))
                .execute()
        return affected.toUpdateResult(command.id)
    }

    /** 저장 전에 토큰 검증값과 사용·폐기 시각의 조합이 올바른지 도메인 규칙으로 확인한다. */
    private fun validate(command: SignupGrantInsertCommand) {
        SignupGrant(
            verificationChallengeId = command.verificationChallengeId,
            email = command.email,
            tokenDigest = command.tokenDigest,
            issuedAt = command.issuedAt,
            expiresAt = command.expiresAt,
            consumedAt = command.consumedAt,
            invalidatedAt = command.invalidatedAt,
        )
    }

    /** DB 행이 사용 가능·사용 완료·폐기 상태 중 하나로 올바른지 검증해 조회 결과로 변환한다. */
    private fun SignupGrantsRecord.toResult(): SignupGrantRecord {
        val grant =
            SignupGrant(
                verificationChallengeId = required(verificationChallengeId, "가입 권한 challenge ID가 없습니다."),
                email = Email.of(required(email, "가입 권한 이메일이 없습니다.")),
                tokenDigest = tokenDigest,
                issuedAt = required(issuedAt, "가입 권한 발급 시각이 없습니다."),
                expiresAt = required(expiresAt, "가입 권한 만료 시각이 없습니다."),
                consumedAt = consumedAt,
                invalidatedAt = invalidatedAt,
            )
        return SignupGrantRecord(
            id = required(id, "가입 권한 ID가 없습니다."),
            verificationChallengeId = grant.verificationChallengeId,
            email = grant.email,
            tokenDigest = grant.tokenDigest,
            issuedAt = grant.issuedAt,
            expiresAt = grant.expiresAt,
            consumedAt = grant.consumedAt,
            invalidatedAt = grant.invalidatedAt,
            status = grant.status,
            createdAt = required(createdAt, "가입 권한 생성 시각이 없습니다."),
            updatedAt = required(updatedAt, "가입 권한 수정 시각이 없습니다."),
        )
    }

    /** 하나의 가입 권한만 변경한다는 저장 계층 계약을 검증한다. */
    private fun Int.toUpdateResult(id: UUID): Boolean =
        when (this) {
            0 -> false
            1 -> true
            else -> persistenceError("가입 권한 수정이 둘 이상의 행에 적용됐습니다. id=$id, rows=$this")
        }

    /** nullable jOOQ 필드에서 DB가 보장해야 하는 필수값 누락을 감지한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** 손상되거나 예상과 다른 DB 결과를 공통 내부 오류로 만든다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
