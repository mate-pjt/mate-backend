package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.application.port.out.account.AccountPhotoUpload
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.result.AccountAuthenticationStateRecord
import kr.co.mate.mate_api.application.port.out.account.result.AccountPhotoCommitResult
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_PROFILE_PHOTO_PENDING_UPLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

@Repository
class AccountPersistenceAdapter(
    private val dsl: DSLContext,
    private val clock: Clock,
) : AccountPort {
    /** 이메일을 identity로 사용하지 않고 연락용 이메일과 profile snapshot을 Account에 저장한다. */
    override fun insert(command: AccountInsertCommand): AccountRecord =
        dsl
            .insertInto(ACCOUNTS)
            .set(ACCOUNTS.EMAIL, command.email.value)
            .set(ACCOUNTS.NAME, command.name)
            .set(ACCOUNTS.BIRTH_DATE, command.birthDate)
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

    /** soft-delete되지 않은 Account 전체 저장 모델을 ID로 조회한다. */
    override fun findById(accountId: Long): AccountRecord? =
        dsl
            .selectFrom(ACCOUNTS)
            .where(ACCOUNTS.ID.eq(accountId))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .fetchOne()
            ?.toAccountRecord()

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

    override fun registerProfilePhotoUpload(
        uploadId: UUID,
        expiresAt: OffsetDateTime,
    ) {
        val pending = ACCOUNT_PROFILE_PHOTO_PENDING_UPLOADS
        // 발급이 없는 동안 남아 있는 행도 만료 시각부터 조회와 확정 조건에서 제외된다.
        dsl.deleteFrom(pending).where(pending.EXPIRES_AT.le(photoTime())).execute()
        dsl
            .insertInto(pending)
            .set(pending.UPLOAD_ID, uploadId)
            .set(pending.EXPIRES_AT, expiresAt)
            .execute()
    }

    override fun isProfilePhotoUploadPending(uploadId: UUID): Boolean {
        val pending = ACCOUNT_PROFILE_PHOTO_PENDING_UPLOADS
        return dsl.fetchExists(pending, pending.UPLOAD_ID.eq(uploadId).and(pending.EXPIRES_AT.gt(photoTime())))
    }

    override fun replaceProfilePhoto(
        upload: AccountPhotoUpload,
        storageKey: String,
    ): AccountPhotoCommitResult =
        dsl.transactionResult { configuration ->
            val tx = DSL.using(configuration)
            // 파일 복사 도중 정지·탈퇴한 계정에는 사진을 저장하지 않는다.
            tx
                .select(ACCOUNTS.ID)
                .from(ACCOUNTS)
                .where(ACCOUNTS.ID.eq(upload.accountId))
                .and(ACCOUNTS.STATUS.eq(AccountStatus.ACTIVE.name))
                .and(ACCOUNTS.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne() ?: return@transactionResult AccountPhotoCommitResult.INACTIVE

            // 잠금을 기다리는 사이 만료된 번호도 거절한다. 사진 저장에 실패하면 대기 번호 삭제도 취소된다.
            val updatedAt = photoTime()
            val pending = ACCOUNT_PROFILE_PHOTO_PENDING_UPLOADS
            val consumed =
                tx
                    .deleteFrom(pending)
                    .where(pending.UPLOAD_ID.eq(upload.uploadId))
                    .and(pending.EXPIRES_AT.gt(updatedAt))
                    .execute()
            if (consumed == 0) return@transactionResult AccountPhotoCommitResult.INVALID_UPLOAD

            val updated =
                tx
                    .update(ACCOUNTS)
                    .set(ACCOUNTS.PROFILE_IMAGE_URL, storageKey)
                    .set(ACCOUNTS.UPDATED_AT, updatedAt)
                    .where(ACCOUNTS.ID.eq(upload.accountId))
                    .execute()
            if (updated != 1) persistenceError("계정 사진 교체와 대기 번호 삭제를 함께 처리할 수 없습니다.")
            AccountPhotoCommitResult.APPLIED
        }

    // DB에서 만료 시각을 비교할 때 다음 마이크로초로 반올림되지 않도록 저장 정밀도로 맞춘다.
    private fun photoTime(): OffsetDateTime = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)

    /** 초대자의 외래 키 검사는 허용하되 탈퇴와 개인 자료 생성은 서로 기다리게 한다. */
    override fun lockActiveAccount(accountId: Long): Boolean =
        dsl
            .select(ACCOUNTS.ID)
            .from(ACCOUNTS)
            .where(ACCOUNTS.ID.eq(accountId))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .and(ACCOUNTS.STATUS.eq(AccountStatus.ACTIVE.name))
            .forNoKeyUpdate()
            .fetchOne() != null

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
            name = name,
            birthDate = birthDate,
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

    /** 손상되거나 예상과 다른 DB 결과를 공통 내부 오류로 만든다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
