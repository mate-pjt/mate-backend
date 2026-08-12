package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationConfirmCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationConfirmedResult
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationIssuedResult
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationRequestCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationResendCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationUseCase
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.VerificationMailPort
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** DB 트랜잭션과 메일 발송을 분리해 실행하고 처리 결과를 API 오류 또는 성공 응답으로 변환한다. */
@Service
class EmailVerificationService(
    private val transactions: EmailVerificationTransactionService,
    private val mailPort: VerificationMailPort,
    private val properties: AuthenticationProperties,
    private val auditPort: AuthenticationAuditPort = AuthenticationAuditPort.NO_OP,
) : EmailVerificationUseCase {
    /** 발송 횟수와 인증 요청을 먼저 저장한 다음 메일을 보내고 그 결과를 별도로 저장한다. */
    override fun request(command: EmailVerificationRequestCommand): EmailVerificationIssuedResult =
        send(transactions.prepareRequest(command.email, command.clientIp))

    /** 기존 인증 ID로 이메일을 찾은 뒤 최초 발송과 같은 발송 절차를 수행한다. */
    override fun resend(command: EmailVerificationResendCommand): EmailVerificationIssuedResult =
        send(transactions.prepareResend(command.verificationId, command.clientIp))

    /** 인증번호 확인 결과를 공개 API 오류 또는 가입 토큰 응답으로 변환한다. */
    override fun confirm(command: EmailVerificationConfirmCommand): EmailVerificationConfirmedResult =
        when (val outcome = transactions.confirm(command.verificationId, command.code, command.clientIp)) {
            is ConfirmationOutcome.Confirmed ->
                EmailVerificationConfirmedResult(outcome.token.value, properties.signupGrantValidity.seconds)
            is ConfirmationOutcome.RateLimited -> rateLimited(outcome.retryAfterSeconds)
            ConfirmationOutcome.Invalid -> throw MateException(AuthenticationErrorCode.VERIFICATION_INVALID)
            ConfirmationOutcome.Expired -> throw MateException(AuthenticationErrorCode.VERIFICATION_EXPIRED)
            ConfirmationOutcome.Locked -> {
                auditPort.record(AuthenticationAuditEvent.EmailLocked(command.verificationId))
                throw MateException(AuthenticationErrorCode.VERIFICATION_LOCKED, LOCKED_RETRY_SECONDS)
            }
            ConfirmationOutcome.AlreadyCompleted -> throw MateException(AuthenticationErrorCode.VERIFICATION_ALREADY_COMPLETED)
            ConfirmationOutcome.EmailRegistered -> throw MateException(AuthenticationErrorCode.EMAIL_ALREADY_REGISTERED)
        }

    /** 메일은 DB 트랜잭션 밖에서 보내고, 성공·실패 결과는 새 트랜잭션에서 저장한다. */
    private fun send(outcome: SendPreparationOutcome): EmailVerificationIssuedResult {
        val prepared =
            when (outcome) {
                is SendPreparationOutcome.Prepared -> outcome.value
                is SendPreparationOutcome.RateLimited -> rateLimited(outcome.retryAfterSeconds)
                SendPreparationOutcome.EmailRegistered -> throw MateException(AuthenticationErrorCode.EMAIL_ALREADY_REGISTERED)
                SendPreparationOutcome.Invalid -> throw MateException(AuthenticationErrorCode.VERIFICATION_INVALID)
            }
        try {
            mailPort.sendVerificationCode(prepared.email, prepared.code)
        } catch (_: RuntimeException) {
            when (transactions.finalizeFailed(prepared)) {
                SendFinalizationOutcome.SendFailed ->
                    throw MateException(AuthenticationErrorCode.EMAIL_DELIVERY_FAILED).also {
                        auditPort.record(AuthenticationAuditEvent.EmailSendFailed(prepared.verificationId))
                    }
                SendFinalizationOutcome.Superseded ->
                    throw MateException(AuthenticationErrorCode.VERIFICATION_ALREADY_COMPLETED)
                SendFinalizationOutcome.EmailRegistered ->
                    throw MateException(AuthenticationErrorCode.EMAIL_ALREADY_REGISTERED)
                SendFinalizationOutcome.Invalid,
                SendFinalizationOutcome.Sent,
                -> throw MateException(AuthenticationErrorCode.VERIFICATION_INVALID)
            }
        }
        return when (transactions.finalizeSent(prepared)) {
            SendFinalizationOutcome.Sent ->
                EmailVerificationIssuedResult(
                    prepared.verificationId,
                    properties.verificationCodeValidity.seconds,
                    properties.resendAfter.seconds,
                )
            SendFinalizationOutcome.EmailRegistered -> throw MateException(AuthenticationErrorCode.EMAIL_ALREADY_REGISTERED)
            SendFinalizationOutcome.SendFailed -> throw MateException(AuthenticationErrorCode.EMAIL_DELIVERY_FAILED)
            SendFinalizationOutcome.Superseded -> throw MateException(AuthenticationErrorCode.VERIFICATION_ALREADY_COMPLETED)
            SendFinalizationOutcome.Invalid -> throw MateException(AuthenticationErrorCode.VERIFICATION_INVALID)
        }
    }

    /** 요청 제한 결과를 클라이언트의 재시도 대기시간이 포함된 공통 예외로 변환한다. */
    private fun rateLimited(retryAfterSeconds: Long): Nothing =
        throw MateException(AuthenticationErrorCode.EMAIL_VERIFICATION_RATE_LIMITED, retryAfterSeconds).also {
            auditPort.record(
                AuthenticationAuditEvent.EmailRateLimited(AuthenticationErrorCode.EMAIL_VERIFICATION_RATE_LIMITED.code),
            )
        }

    private companion object {
        const val LOCKED_RETRY_SECONDS = 60L
    }
}
