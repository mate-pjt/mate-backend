package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

@Repository
class AccountPersistenceAdapter(
    private val dsl: DSLContext,
) : AccountPort {
    override fun insert(command: AccountInsertCommand): AccountRecord =
        dsl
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
            ?: persistenceError("계정 저장 결과를 반환받지 못했습니다. email=${command.email.value}")

    override fun findById(accountId: Long): AccountRecord? =
        dsl
            .selectFrom(ACCOUNTS)
            .where(ACCOUNTS.ID.eq(accountId))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .fetchOne()
            ?.toAccountRecord()

    override fun findByEmail(email: Email): AccountRecord? =
        dsl
            .selectFrom(ACCOUNTS)
            .where(ACCOUNTS.EMAIL.eq(email.value))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .fetchOne()
            ?.toAccountRecord()

    override fun findByIdForUpdate(accountId: Long): AccountRecord? =
        dsl
            .selectFrom(ACCOUNTS)
            .where(ACCOUNTS.ID.eq(accountId))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?.toAccountRecord()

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

    private fun String.toAccountStatus(): AccountStatus =
        runCatching { AccountStatus.valueOf(this) }
            .getOrElse { persistenceError("저장된 계정 상태가 올바르지 않습니다. status=$this") }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
