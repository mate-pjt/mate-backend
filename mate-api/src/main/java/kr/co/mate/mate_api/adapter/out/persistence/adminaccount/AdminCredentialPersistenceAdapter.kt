package kr.co.mate.mate_api.adapter.out.persistence.adminaccount

import kr.co.mate.mate_api.application.port.out.adminaccount.AdminCredentialPort
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminLoginCredential
import kr.co.mate.mate_api.domain.adminaccount.AdminCredential
import kr.co.mate.mate_api.domain.adminaccount.AdminPasswordKind
import kr.co.mate.mate_api.generated.jooq.tables.records.AdminAccountCredentialsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_ACCOUNT_CREDENTIALS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 관리자 비밀번호 표를 jOOQ로 읽고 쓴다. */
@Repository
class AdminCredentialPersistenceAdapter(
    private val dsl: DSLContext,
) : AdminCredentialPort {
    /** 한 문장 upsert라 동시에 두 번 발급해도 행은 하나이고, 나중에 끝난 발급의 값이 남는다. */
    override fun saveTemporary(
        adminAccountId: Long,
        passwordHash: String,
        expiresAt: OffsetDateTime,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(ADMIN_ACCOUNT_CREDENTIALS)
            .set(ADMIN_ACCOUNT_CREDENTIALS.ADMIN_ACCOUNT_ID, adminAccountId)
            .set(ADMIN_ACCOUNT_CREDENTIALS.PASSWORD_HASH, passwordHash)
            .set(ADMIN_ACCOUNT_CREDENTIALS.PASSWORD_KIND, AdminPasswordKind.TEMPORARY.name)
            .set(ADMIN_ACCOUNT_CREDENTIALS.TEMPORARY_EXPIRES_AT, expiresAt)
            .set(ADMIN_ACCOUNT_CREDENTIALS.FAILED_ATTEMPT_COUNT, 0)
            .setNull(ADMIN_ACCOUNT_CREDENTIALS.LOCKED_UNTIL)
            .set(ADMIN_ACCOUNT_CREDENTIALS.PASSWORD_CHANGED_AT, now)
            .set(ADMIN_ACCOUNT_CREDENTIALS.UPDATED_AT, now)
            .onConflict(ADMIN_ACCOUNT_CREDENTIALS.ADMIN_ACCOUNT_ID)
            .doUpdate()
            .set(ADMIN_ACCOUNT_CREDENTIALS.PASSWORD_HASH, passwordHash)
            .set(ADMIN_ACCOUNT_CREDENTIALS.PASSWORD_KIND, AdminPasswordKind.TEMPORARY.name)
            .set(ADMIN_ACCOUNT_CREDENTIALS.TEMPORARY_EXPIRES_AT, expiresAt)
            .set(ADMIN_ACCOUNT_CREDENTIALS.FAILED_ATTEMPT_COUNT, 0)
            .setNull(ADMIN_ACCOUNT_CREDENTIALS.LOCKED_UNTIL)
            .set(ADMIN_ACCOUNT_CREDENTIALS.PASSWORD_CHANGED_AT, now)
            .set(ADMIN_ACCOUNT_CREDENTIALS.UPDATED_AT, now)
            .execute()
    }

    /** 계정과 비밀번호 행을 이어 읽고 비밀번호 행만 FOR UPDATE로 잠근다(FOR UPDATE OF). */
    override fun findByLoginIdForUpdate(loginId: String): AdminLoginCredential? =
        dsl
            .select(ADMIN_ACCOUNTS.asterisk(), ADMIN_ACCOUNT_CREDENTIALS.asterisk())
            .from(ADMIN_ACCOUNT_CREDENTIALS)
            .join(ADMIN_ACCOUNTS)
            .on(ADMIN_ACCOUNTS.ID.eq(ADMIN_ACCOUNT_CREDENTIALS.ADMIN_ACCOUNT_ID))
            .where(ADMIN_ACCOUNTS.EMAIL.eq(loginId))
            .forUpdate()
            .of(ADMIN_ACCOUNT_CREDENTIALS)
            .fetchOne()
            ?.let { row ->
                AdminLoginCredential(
                    toAdminAccount(row.into(ADMIN_ACCOUNTS)),
                    toAdminCredential(row.into(ADMIN_ACCOUNT_CREDENTIALS)),
                )
            }

    override fun updateFailures(
        adminAccountId: Long,
        failedAttemptCount: Int,
        lockedUntil: OffsetDateTime?,
        now: OffsetDateTime,
    ) {
        dsl
            .update(ADMIN_ACCOUNT_CREDENTIALS)
            .set(ADMIN_ACCOUNT_CREDENTIALS.FAILED_ATTEMPT_COUNT, failedAttemptCount)
            .set(ADMIN_ACCOUNT_CREDENTIALS.LOCKED_UNTIL, lockedUntil)
            .set(ADMIN_ACCOUNT_CREDENTIALS.UPDATED_AT, now)
            .where(ADMIN_ACCOUNT_CREDENTIALS.ADMIN_ACCOUNT_ID.eq(adminAccountId))
            .execute()
    }

    override fun savePermanent(
        adminAccountId: Long,
        passwordHash: String,
        now: OffsetDateTime,
    ) {
        dsl
            .update(ADMIN_ACCOUNT_CREDENTIALS)
            .set(ADMIN_ACCOUNT_CREDENTIALS.PASSWORD_HASH, passwordHash)
            .set(ADMIN_ACCOUNT_CREDENTIALS.PASSWORD_KIND, AdminPasswordKind.PERMANENT.name)
            .setNull(ADMIN_ACCOUNT_CREDENTIALS.TEMPORARY_EXPIRES_AT)
            .set(ADMIN_ACCOUNT_CREDENTIALS.FAILED_ATTEMPT_COUNT, 0)
            .setNull(ADMIN_ACCOUNT_CREDENTIALS.LOCKED_UNTIL)
            .set(ADMIN_ACCOUNT_CREDENTIALS.PASSWORD_CHANGED_AT, now)
            .set(ADMIN_ACCOUNT_CREDENTIALS.UPDATED_AT, now)
            .where(ADMIN_ACCOUNT_CREDENTIALS.ADMIN_ACCOUNT_ID.eq(adminAccountId))
            .execute()
    }
}

private fun toAdminCredential(record: AdminAccountCredentialsRecord): AdminCredential =
    AdminCredential(
        adminAccountId = requireNotNull(record.adminAccountId),
        passwordHash = requireNotNull(record.passwordHash),
        kind = AdminPasswordKind.valueOf(requireNotNull(record.passwordKind)),
        temporaryExpiresAt = record.temporaryExpiresAt,
        failedAttemptCount = requireNotNull(record.failedAttemptCount),
        lockedUntil = record.lockedUntil,
    )
