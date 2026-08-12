package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.exception.AccountEmailConflictException
import kr.co.mate.mate_api.application.port.out.account.result.AccountAuthenticationCredentialRecord
import kr.co.mate.mate_api.application.port.out.account.result.AccountAuthenticationStateRecord
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

@Repository
class AccountPersistenceAdapter(
    private val dsl: DSLContext,
) : AccountPort {
    /** Account를 저장하고 accounts_email_key 충돌만 이메일 중복 오류로 제한 변환한다. */
    override fun insert(command: AccountInsertCommand): AccountRecord {
        try {
            return dsl
                .insertInto(ACCOUNTS)
                .set(ACCOUNTS.EMAIL, command.email.value)
                .set(ACCOUNTS.PASSWORD_HASH, command.passwordHash)
                .set(ACCOUNTS.NAME, command.name)
                .set(ACCOUNTS.MOBILE_PHONE, command.mobilePhone?.value)
                .set(ACCOUNTS.PROFILE_IMAGE_URL, command.profileImageUrl)
                .set(ACCOUNTS.EMAIL_VERIFIED_AT, command.emailVerifiedAt)
                .set(ACCOUNTS.TWO_FACTOR_ENABLED, command.twoFactorEnabled)
                .set(ACCOUNTS.STATUS, command.status.name)
                .set(ACCOUNTS.CREATED_AT, command.createdAt)
                .set(ACCOUNTS.UPDATED_AT, command.createdAt)
                .set(ACCOUNTS.DELETED_AT, null as OffsetDateTime?)
                .returning()
                .fetchOne()
                ?.toAccountRecord()
                ?: persistenceError("계정 저장 결과를 반환받지 못했습니다.")
        } catch (exception: DataIntegrityViolationException) {
            if (exception.postgresConstraintName() == ACCOUNT_EMAIL_UNIQUE_CONSTRAINT) {
                throw AccountEmailConflictException(command.email, exception)
            }
            throw exception
        }
    }

    /** soft-delete되지 않은 Account 전체 저장 모델을 ID로 조회한다. */
    override fun findById(accountId: Long): AccountRecord? =
        dsl
            .selectFrom(ACCOUNTS)
            .where(ACCOUNTS.ID.eq(accountId))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .fetchOne()
            ?.toAccountRecord()

    /** 정규화 이메일을 사용하는 미삭제 Account 존재 여부만 조회한다. */
    override fun existsByEmail(email: Email): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(ACCOUNTS)
                .where(ACCOUNTS.EMAIL.eq(email.value))
                .and(ACCOUNTS.DELETED_AT.isNull),
        )

    /** 로그인에 필요한 ID·password hash·상태만 이메일로 조회한다. */
    override fun findAuthenticationCredentialByEmail(email: Email): AccountAuthenticationCredentialRecord? =
        dsl
            .select(ACCOUNTS.ID, ACCOUNTS.PASSWORD_HASH, ACCOUNTS.STATUS)
            .from(ACCOUNTS)
            .where(ACCOUNTS.EMAIL.eq(email.value))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .fetchOne()
            ?.let { record ->
                AccountAuthenticationCredentialRecord(
                    accountId = required(record[ACCOUNTS.ID], "인증 credential 계정 ID가 없습니다."),
                    passwordHash = required(record[ACCOUNTS.PASSWORD_HASH], "인증 credential 비밀번호 hash가 없습니다."),
                    status = required(record[ACCOUNTS.STATUS], "인증 credential 계정 상태가 없습니다.").toAccountStatus(),
                )
            }

    /** access 인증에 필요한 ID·상태만 조회한다. */
    override fun findAuthenticationStateById(accountId: Long): AccountAuthenticationStateRecord? =
        dsl
            .select(ACCOUNTS.ID, ACCOUNTS.STATUS)
            .from(ACCOUNTS)
            .where(ACCOUNTS.ID.eq(accountId))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .fetchOne()
            ?.let { record ->
                AccountAuthenticationStateRecord(
                    accountId = required(record[ACCOUNTS.ID], "인증 상태 계정 ID가 없습니다."),
                    status = required(record[ACCOUNTS.STATUS], "인증 상태 계정 상태가 없습니다.").toAccountStatus(),
                )
            }

    /** 상태 변경 transaction을 위해 Account 전체 저장 행을 잠가 읽는다. */
    override fun findByIdForUpdate(accountId: Long): AccountRecord? =
        dsl
            .selectFrom(ACCOUNTS)
            .where(ACCOUNTS.ID.eq(accountId))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?.toAccountRecord()

    /** 현재 상태가 예상값과 일치할 때만 상태를 원자적으로 변경한다. */
    override fun updateStatus(
        accountId: Long,
        expected: AccountStatus,
        next: AccountStatus,
        updatedAt: OffsetDateTime,
    ): Boolean {
        if (accountId <= 0L) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "계정 ID는 양수여야 합니다. accountId=$accountId")
        }
        expected.requireTransitionTo(next)

        val affectedRows =
            dsl
                .update(ACCOUNTS)
                .set(ACCOUNTS.STATUS, next.name)
                .set(ACCOUNTS.UPDATED_AT, updatedAt)
                .where(ACCOUNTS.ID.eq(accountId))
                .and(ACCOUNTS.STATUS.eq(expected.name))
                .and(ACCOUNTS.DELETED_AT.isNull)
                .execute()

        return when (affectedRows) {
            0 -> false
            1 -> true
            else -> persistenceError("계정 상태 변경이 둘 이상의 행에 적용되었습니다. accountId=$accountId, rows=$affectedRows")
        }
    }

    /** nullable jOOQ record를 필수값이 검증된 Account 저장 모델로 바꾼다. */
    private fun AccountsRecord.toAccountRecord(): AccountRecord =
        AccountRecord(
            id = required(id, "저장된 계정 ID가 없습니다."),
            email = Email.of(required(email, "저장된 계정 이메일이 없습니다.")),
            passwordHash = required(passwordHash, "저장된 계정 비밀번호 해시가 없습니다."),
            name = name,
            mobilePhone = mobilePhone?.let(PhoneNumber::of),
            profileImageUrl = profileImageUrl,
            emailVerifiedAt = emailVerifiedAt,
            twoFactorEnabled = required(twoFactorEnabled, "저장된 계정 2차 인증 설정이 없습니다."),
            status = required(status, "저장된 계정 상태가 없습니다.").toAccountStatus(),
            createdAt = required(createdAt, "저장된 계정 생성 시각이 없습니다."),
            updatedAt = required(updatedAt, "저장된 계정 수정 시각이 없습니다."),
            deletedAt = deletedAt,
        )

    /** 알 수 없는 DB 상태 문자열을 내부 영속성 오류로 변환한다. */
    private fun String.toAccountStatus(): AccountStatus =
        runCatching { AccountStatus.valueOf(this) }
            .getOrElse { persistenceError("저장된 계정 상태가 올바르지 않습니다. status=$this") }

    /** nullable jOOQ 필드에서 DB가 보장해야 하는 필수값 누락을 감지한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** PostgreSQL 예외 chain에서 실제로 위반된 constraint 이름만 추출한다. */
    private fun DataIntegrityViolationException.postgresConstraintName(): String? {
        var current: Throwable? = this
        while (current != null) {
            if (current is PSQLException) {
                return current.serverErrorMessage?.constraint
            }
            current = current.cause
        }
        return null
    }

    /** 손상되거나 예상과 다른 DB 결과를 공통 내부 오류로 만든다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    companion object {
        private const val ACCOUNT_EMAIL_UNIQUE_CONSTRAINT = "accounts_email_key"
    }
}
