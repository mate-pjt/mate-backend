package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.EmailVerificationPort
import kr.co.mate.mate_api.application.port.out.auth.SignupGrantPort
import kr.co.mate.mate_api.application.port.out.auth.command.EmailVerificationChallengeInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.EmailVerificationChallengeUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.EmailVerificationChallengeRecord
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedSignupToken
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.application.port.out.auth.result.SignupGrantRecord
import kr.co.mate.mate_api.domain.auth.entity.EmailVerificationChallenge
import kr.co.mate.mate_api.domain.auth.entity.SignupGrant
import kr.co.mate.mate_api.domain.auth.enums.EmailVerificationChallengeStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 메일 발송 전 준비, 발송 결과 저장, 인증번호 확인을 각각 독립된 트랜잭션으로 처리한다. */
@Service
class EmailVerificationTransactionService(
    private val accountPort: AccountPort,
    private val verificationPort: EmailVerificationPort,
    private val rateLimitService: AuthRateLimitService,
    private val signupGrantPort: SignupGrantPort,
    private val secrets: AuthenticationSecretPort,
    private val properties: AuthenticationProperties,
    private val clock: Clock,
) {
    /** 발송 횟수를 선점하고 현재 활성 가입 권한 ID를 기억한 뒤 메일 발송 대기 상태의 인증 요청을 저장한다. */
    @Transactional
    fun prepareRequest(
        email: Email,
        clientIp: String,
    ): SendPreparationOutcome = prepare(email, clientIp)

    /** 기존 인증 요청의 이메일을 찾아 최초 발송과 동일하게 횟수를 선점하고 새 인증 요청을 저장한다. */
    @Transactional
    fun prepareResend(
        verificationId: UUID,
        clientIp: String,
    ): SendPreparationOutcome {
        val previous = verificationPort.findById(verificationId) ?: return SendPreparationOutcome.Invalid
        return prepare(previous.email, clientIp)
    }

    /**
     * 같은 이메일에서 아직 끝나지 않은 인증 요청을 생성 순서대로 모두 잠그고 이미 반영된 발송 성공은 그대로 반환한다.
     * 메일 발송 대기 상태인 요청만 현재 요청이 가장 최신인지 확인한다.
     * 더 최신 요청이 있으면 현재 요청만 폐기한다. 현재 요청이 최신일 때만 가입 여부와 발송 중 새 가입 권한 생성 여부를 확인한다.
     * 모든 검사를 통과하면 이전 인증 요청만 폐기하고 현재 인증번호를 확인 가능한 상태로 만든다.
     */
    @Transactional
    fun finalizeSent(prepared: PreparedEmailVerification): SendFinalizationOutcome {
        val openChallenges = verificationPort.findOpenByEmailForUpdate(prepared.email)
        val currentIndex = openChallenges.indexOfFirst { it.id == prepared.verificationId }
        if (currentIndex < 0) {
            return verificationPort.findById(prepared.verificationId)?.terminalOutcome() ?: SendFinalizationOutcome.Invalid
        }
        val current = openChallenges[currentIndex]
        if (current.status == EmailVerificationChallengeStatus.SENT) return SendFinalizationOutcome.Sent
        if (current.status != EmailVerificationChallengeStatus.PENDING_SEND) return current.terminalOutcome()

        val now = OffsetDateTime.now(clock)
        if (currentIndex < openChallenges.lastIndex) {
            current.toDomain().also { it.supersede(now) }.persist(current.id, now)
            return SendFinalizationOutcome.Superseded
        }
        val activeGrant = signupGrantPort.findActiveByEmailForUpdate(current.email)
        if (accountPort.existsByEmail(current.email)) {
            current.toDomain().also { it.supersede(now) }.persist(current.id, now)
            return SendFinalizationOutcome.EmailRegistered
        }
        if (activeGrant != null && activeGrant.id != prepared.preexistingGrantId) {
            current.toDomain().also { it.supersede(now) }.persist(current.id, now)
            return SendFinalizationOutcome.Superseded
        }
        openChallenges
            .take(currentIndex)
            .forEach { open -> open.toDomain().also { it.supersede(now) }.persist(open.id, now) }
        current.toDomain().also { it.markSent(now, properties.verificationCodeValidity) }.persist(current.id, now)
        return SendFinalizationOutcome.Sent
    }

    /** 메일 발송을 기다리는 인증 요청에 한해서만 발송 실패를 기록하며, 이미 끝난 요청은 되돌리지 않는다. */
    @Transactional
    fun finalizeFailed(prepared: PreparedEmailVerification): SendFinalizationOutcome {
        val now = OffsetDateTime.now(clock)
        val current = verificationPort.findByIdForUpdate(prepared.verificationId) ?: return SendFinalizationOutcome.Invalid
        if (current.status != EmailVerificationChallengeStatus.PENDING_SEND) return current.terminalOutcome()
        current.toDomain().also { it.markSendFailed(now) }.persist(current.id, now)
        return SendFinalizationOutcome.SendFailed
    }

    /**
     * IP별 실패 제한을 먼저 확인하고, 틀린 인증번호는 실패 횟수와 함께 저장하며 다섯 번째 실패에는 요청을 잠근다.
     * 인증번호가 맞으면 기존 가입 권한 폐기, 새 가입 권한 발급과 인증 완료 상태를 모두 함께 저장한다.
     */
    @Transactional
    fun confirm(
        verificationId: UUID,
        code: String,
        clientIp: String,
    ): ConfirmationOutcome {
        val now = OffsetDateTime.now(clock)
        val failureLimit = rateLimitService.lockVerificationFailure(clientIp, now)
        if (failureLimit is VerificationFailureLimit.Blocked) return ConfirmationOutcome.RateLimited(failureLimit.retryAfterSeconds)
        failureLimit as VerificationFailureLimit.Allowed
        val record = verificationPort.findByIdForUpdate(verificationId)
        if (record == null) {
            rateLimitService.recordVerificationFailure(failureLimit, now)
            return ConfirmationOutcome.Invalid
        }
        when (record.status) {
            EmailVerificationChallengeStatus.EXPIRED -> return ConfirmationOutcome.Expired
            EmailVerificationChallengeStatus.LOCKED -> return ConfirmationOutcome.Locked
            EmailVerificationChallengeStatus.VERIFIED -> return ConfirmationOutcome.AlreadyCompleted
            EmailVerificationChallengeStatus.SENT -> Unit
            else -> {
                rateLimitService.recordVerificationFailure(failureLimit, now)
                return ConfirmationOutcome.Invalid
            }
        }
        val challenge = record.toDomain()
        val expiresAt = requireNotNull(record.expiresAt)
        if (!now.isBefore(expiresAt)) {
            challenge.expire(now)
            challenge.persist(record.id, now)
            return ConfirmationOutcome.Expired
        }
        val digest = requireNotNull(record.codeDigest)
        if (!secrets.matchesVerificationCode(record.id, record.email, code, digest)) {
            val locked = challenge.recordFailedAttempt(now)
            challenge.persist(record.id, now)
            rateLimitService.recordVerificationFailure(failureLimit, now)
            return if (locked) ConfirmationOutcome.Locked else ConfirmationOutcome.Invalid
        }
        val activeGrant = signupGrantPort.findActiveByEmailForUpdate(record.email)
        if (accountPort.existsByEmail(record.email)) {
            challenge.supersede(now)
            challenge.persist(record.id, now)
            return ConfirmationOutcome.EmailRegistered
        }

        val token = secrets.generateSignupToken()
        challenge.verify(now)
        challenge.persist(record.id, now)
        activeGrant?.let { active ->
            val grant = active.toDomain()
            grant.invalidate(now)
            persistGrant(active.id, grant, now)
        }
        val grantId = UUID.randomUUID()
        signupGrantPort.insert(
            SignupGrantInsertCommand(
                id = grantId,
                verificationChallengeId = record.id,
                email = record.email,
                tokenDigest = token.digest,
                issuedAt = now,
                expiresAt = now.plus(properties.signupGrantValidity),
                consumedAt = null,
                invalidatedAt = null,
                createdAt = now,
            ),
        )
        return ConfirmationOutcome.Confirmed(token)
    }

    /**
     * 이메일·IP별 발송 횟수를 먼저 선점하고, 메일 발송 직전에 존재한 가입 권한 ID를 함께 반환한다.
     * 이 ID는 발송 중 새로 생긴 가입 권한과 원래 있던 가입 권한을 구분할 때 사용한다.
     */
    private fun prepare(
        email: Email,
        clientIp: String,
    ): SendPreparationOutcome {
        if (accountPort.existsByEmail(email)) return SendPreparationOutcome.EmailRegistered
        val now = OffsetDateTime.now(clock)
        return when (val decision = rateLimitService.reserveEmailSend(email, clientIp, now)) {
            is RateLimitDecision.Blocked -> SendPreparationOutcome.RateLimited(decision.retryAfterSeconds)
            RateLimitDecision.Allowed -> {
                val preexistingGrantId = signupGrantPort.findActiveByEmailForUpdate(email)?.id
                if (accountPort.existsByEmail(email)) return SendPreparationOutcome.EmailRegistered
                val id = UUID.randomUUID()
                val code = secrets.generateVerificationCode(id, email)
                verificationPort.insert(
                    EmailVerificationChallengeInsertCommand(
                        id,
                        email,
                        code.digest,
                        EmailVerificationChallengeStatus.PENDING_SEND,
                        0,
                        now,
                        null,
                        null,
                        null,
                        now,
                    ),
                )
                SendPreparationOutcome.Prepared(PreparedEmailVerification(id, email, code, preexistingGrantId))
            }
        }
    }

    /** 인증 요청의 상태 변경 결과를 저장하고 대상 행이 사라졌다면 전체 처리를 실패시킨다. */
    private fun EmailVerificationChallenge.persist(
        id: UUID,
        now: OffsetDateTime,
    ) {
        if (!verificationPort.update(
                EmailVerificationChallengeUpdateCommand(
                    id,
                    codeDigest,
                    status,
                    failedAttemptCount,
                    sentAt,
                    expiresAt,
                    completedAt,
                    now,
                ),
            )
        ) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    /** 기존 가입 권한의 사용 또는 폐기 결과를 저장하며 대상 행이 사라진 경우 전체 처리를 실패시킨다. */
    private fun persistGrant(
        id: UUID,
        grant: SignupGrant,
        now: OffsetDateTime,
    ) {
        if (!signupGrantPort.update(SignupGrantUpdateCommand(id, grant.tokenDigest, grant.consumedAt, grant.invalidatedAt, now))) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    /** DB에서 읽은 인증 요청이 상태별 필수값을 갖췄는지 검증해 도메인 객체로 복원한다. */
    private fun EmailVerificationChallengeRecord.toDomain() =
        EmailVerificationChallenge(email, codeDigest, status, failedAttemptCount, requestedAt, sentAt, expiresAt, completedAt)

    /** DB에서 읽은 가입 권한이 활성·사용·폐기 상태 중 하나로 올바른지 검증해 도메인 객체로 복원한다. */
    private fun SignupGrantRecord.toDomain() =
        SignupGrant(verificationChallengeId, email, tokenDigest, issuedAt, expiresAt, consumedAt, invalidatedAt)

    /** 늦게 끝난 메일 발송이 이미 폐기·완료·만료된 인증 요청을 다시 사용 가능하게 만들지 않도록 기존 상태를 반환한다. */
    private fun EmailVerificationChallengeRecord.terminalOutcome(): SendFinalizationOutcome =
        when (status) {
            EmailVerificationChallengeStatus.SUPERSEDED,
            EmailVerificationChallengeStatus.VERIFIED,
            EmailVerificationChallengeStatus.EXPIRED,
            EmailVerificationChallengeStatus.LOCKED,
            -> SendFinalizationOutcome.Superseded
            EmailVerificationChallengeStatus.SEND_FAILED -> SendFinalizationOutcome.SendFailed
            else -> SendFinalizationOutcome.Invalid
        }
}

/** 메일 발송에 필요한 값과 발송 직전에 존재했던 가입 권한 ID를 발송 결과 저장 단계까지 전달한다. */
class PreparedEmailVerification(
    val verificationId: UUID,
    val email: Email,
    val code: GeneratedVerificationCode,
    val preexistingGrantId: UUID?,
) {
    /** 메일 본문에 사용할 인증번호 원문이 로그에 노출되지 않게 한다. */
    override fun toString(): String = "PreparedEmailVerification(verificationId=$verificationId, secrets=[REDACTED])"
}

/** 발송 횟수 선점과 인증 요청 저장이 끝나 실제 메일을 보낼 수 있는지 나타낸다. */
sealed interface SendPreparationOutcome {
    data class Prepared(
        val value: PreparedEmailVerification,
    ) : SendPreparationOutcome

    data class RateLimited(
        val retryAfterSeconds: Long,
    ) : SendPreparationOutcome

    data object EmailRegistered : SendPreparationOutcome

    data object Invalid : SendPreparationOutcome
}

/** 메일 발송 결과를 DB에 저장한 뒤 외부에 전달할 최종 결과다. */
enum class SendFinalizationOutcome { Sent, Superseded, SendFailed, EmailRegistered, Invalid }

/** 인증번호 확인 결과와 새 가입 토큰을 외부 요청 처리 서비스에 전달한다. */
sealed interface ConfirmationOutcome {
    class Confirmed(
        val token: GeneratedSignupToken,
    ) : ConfirmationOutcome

    data class RateLimited(
        val retryAfterSeconds: Long,
    ) : ConfirmationOutcome

    data object Invalid : ConfirmationOutcome

    data object Expired : ConfirmationOutcome

    data object Locked : ConfirmationOutcome

    data object AlreadyCompleted : ConfirmationOutcome

    data object EmailRegistered : ConfirmationOutcome
}
