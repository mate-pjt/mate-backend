package kr.co.mate.mate_api.adapter.out.persistence.auth.socialsignup

import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionRecord
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.generated.jooq.tables.SocialSignupTransactions
import kr.co.mate.mate_api.generated.jooq.tables.records.SocialSignupTransactionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.SOCIAL_SIGNUP_TRANSACTIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** jOOQ로 social signup ticket의 교체·조회·소비 lifecycle을 조건부 갱신한다. */
@Repository
class SocialSignupTransactionPersistenceAdapter(
    private val dsl: DSLContext,
) : SocialSignupTransactionPort {
    /** 같은 provider subject의 PENDING 거래를 callback 확정 transaction 동안 잠근다. */
    override fun findPendingByProviderAndSubjectForUpdate(
        provider: SocialAuthProvider,
        subject: SocialSubject,
    ): SocialSignupTransactionRecord? =
        dsl
            .selectFrom(SOCIAL_SIGNUP_TRANSACTIONS)
            .where(SOCIAL_SIGNUP_TRANSACTIONS.PROVIDER.eq(provider.name))
            .and(SOCIAL_SIGNUP_TRANSACTIONS.SUBJECT.eq(subject.value))
            .and(SOCIAL_SIGNUP_TRANSACTIONS.STATUS.eq(SocialSignupStatus.PENDING.name))
            .forUpdate()
            .fetchOne()
            ?.toRecord()

    /** Google이 검증한 profile과 token digest를 새 PENDING 거래로 저장한다. */
    override fun insertIfAbsent(command: SocialSignupTransactionInsertCommand): SocialSignupTransactionRecord? =
        dsl
            .insertInto(SOCIAL_SIGNUP_TRANSACTIONS)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.ID, command.id)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.PROVIDER, command.provider.name)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.SUBJECT, command.subject.value)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.TOKEN_DIGEST, command.tokenDigest)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.VERIFIED_EMAIL, command.verifiedEmail.value)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.SUGGESTED_NAME, command.suggestedName)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.PROFILE_IMAGE_URL, command.profileImageUrl)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.RETURN_TO, command.returnTo)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.RETURN_ORIGIN, command.returnOrigin)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.STATUS, SocialSignupStatus.PENDING.name)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.ISSUED_AT, command.issuedAt)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.EXPIRES_AT, command.expiresAt)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.CREATED_AT, command.issuedAt)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.UPDATED_AT, command.issuedAt)
            .onConflictDoNothing()
            .returning()
            .fetchOne()
            ?.toRecord()

    /** 시도 ID와 일치하는 거래를 current 화면 조회용으로 읽는다. */
    override fun findById(flowId: UUID): SocialSignupTransactionRecord? = SOCIAL_SIGNUP_TRANSACTIONS.selectById(flowId, forUpdate = false)

    /** 시도 ID와 일치하는 거래를 가입 완료 transaction 동안 잠근다. */
    override fun findByIdForUpdate(flowId: UUID): SocialSignupTransactionRecord? =
        SOCIAL_SIGNUP_TRANSACTIONS.selectById(flowId, forUpdate = true)

    /** 기존 PENDING 거래를 REPLACED로 바꾸며 token digest를 같은 SQL에서 제거한다. */
    override fun markReplaced(
        transactionId: UUID,
        reason: SocialSignupFailureReason,
        replacedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(SOCIAL_SIGNUP_TRANSACTIONS)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.STATUS, SocialSignupStatus.REPLACED.name)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.TOKEN_DIGEST, null as String?)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.FAILURE_REASON, reason.name)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.FAILED_AT, replacedAt)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.UPDATED_AT, replacedAt)
            .where(SOCIAL_SIGNUP_TRANSACTIONS.ID.eq(transactionId))
            .and(SOCIAL_SIGNUP_TRANSACTIONS.STATUS.eq(SocialSignupStatus.PENDING.name))
            .execute()
            .singleRowChanged("소셜 가입 거래 교체", transactionId)

    /** 완료한 PENDING 거래를 CONSUMED로 바꾸며 token digest를 같은 SQL에서 제거한다. */
    override fun markConsumed(
        transactionId: UUID,
        consumedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(SOCIAL_SIGNUP_TRANSACTIONS)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.STATUS, SocialSignupStatus.CONSUMED.name)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.TOKEN_DIGEST, null as String?)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.CONSUMED_AT, consumedAt)
            .set(SOCIAL_SIGNUP_TRANSACTIONS.UPDATED_AT, consumedAt)
            .where(SOCIAL_SIGNUP_TRANSACTIONS.ID.eq(transactionId))
            .and(SOCIAL_SIGNUP_TRANSACTIONS.STATUS.eq(SocialSignupStatus.PENDING.name))
            .execute()
            .singleRowChanged("소셜 가입 거래 소비", transactionId)

    /** 선택적인 잠금 여부에 맞춰 같은 시도 ID 조회 SQL을 한 곳에서 조립한다. */
    private fun SocialSignupTransactions.selectById(
        flowId: UUID,
        forUpdate: Boolean,
    ): SocialSignupTransactionRecord? {
        val query = dsl.selectFrom(this).where(ID.eq(flowId))
        return if (forUpdate) query.forUpdate().fetchOne()?.toRecord() else query.fetchOne()?.toRecord()
    }

    /** jOOQ 저장 행을 필수값과 enum이 검증된 application record로 바꾼다. */
    private fun SocialSignupTransactionsRecord.toRecord(): SocialSignupTransactionRecord =
        SocialSignupTransactionRecord(
            id = required(id, "소셜 가입 거래 ID가 없습니다."),
            provider = required(provider, "소셜 가입 provider가 없습니다.").toProvider(),
            subject = required(subject, "소셜 가입 subject가 없습니다.").toSubject(),
            tokenDigest = tokenDigest,
            verifiedEmail = Email.of(required(verifiedEmail, "소셜 가입 확인 이메일이 없습니다.")),
            suggestedName = suggestedName,
            profileImageUrl = profileImageUrl,
            returnTo = required(returnTo, "소셜 가입 returnTo가 없습니다."),
            returnOrigin = required(returnOrigin, "소셜 가입 시작 프론트가 없습니다."),
            status = required(status, "소셜 가입 상태가 없습니다.").toStatus(),
            failureReason = failureReason?.toFailureReason(),
            issuedAt = required(issuedAt, "소셜 가입 발급 시각이 없습니다."),
            expiresAt = required(expiresAt, "소셜 가입 만료 시각이 없습니다."),
            consumedAt = consumedAt,
            failedAt = failedAt,
        )

    /** 저장 provider를 지원 enum으로 제한한다. */
    private fun String.toProvider(): SocialAuthProvider =
        runCatching { SocialAuthProvider.valueOf(this) }
            .getOrElse { persistenceError("저장된 소셜 가입 provider가 올바르지 않습니다. provider=$this") }

    /** 저장 subject가 domain 불변식을 어기면 내부 저장 오류로 구분한다. */
    private fun String.toSubject(): SocialSubject =
        runCatching { SocialSubject.of(this) }
            .getOrElse { persistenceError("저장된 소셜 가입 subject가 올바르지 않습니다.") }

    /** 저장 lifecycle을 지원 enum으로 제한한다. */
    private fun String.toStatus(): SocialSignupStatus =
        runCatching { SocialSignupStatus.valueOf(this) }
            .getOrElse { persistenceError("저장된 소셜 가입 상태가 올바르지 않습니다. status=$this") }

    /** 저장 실패 사유를 지원 enum으로 제한한다. */
    private fun String.toFailureReason(): SocialSignupFailureReason =
        runCatching { SocialSignupFailureReason.valueOf(this) }
            .getOrElse { persistenceError("저장된 소셜 가입 실패 사유가 올바르지 않습니다. reason=$this") }

    /** 조건부 상태 갱신이 한 행에만 적용됐는지 판정한다. */
    private fun Int.singleRowChanged(
        operation: String,
        transactionId: UUID,
    ): Boolean =
        when (this) {
            0 -> false
            1 -> true
            else -> persistenceError("$operation 결과가 둘 이상의 행입니다. transactionId=$transactionId, rows=$this")
        }

    /** nullable jOOQ 값을 필수 저장값으로 변환한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** 저장 불변식과 다른 결과를 공통 내부 오류로 바꾼다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
