package kr.co.mate.mate_api.application.port.input.auth

/** 이메일 인증번호 발급·재발송·확인을 수행한다. */
interface EmailVerificationUseCase {
    /** 이메일·IP 제한을 적용하고 새 인증번호 발송을 완료한다. */
    fun request(command: EmailVerificationRequestCommand): EmailVerificationIssuedResult

    /** 기존 인증 ID의 이메일을 기준으로 새 인증번호 발송을 완료한다. */
    fun resend(command: EmailVerificationResendCommand): EmailVerificationIssuedResult

    /** 인증번호를 확인하고 성공 시 일회성 가입 token을 발급한다. */
    fun confirm(command: EmailVerificationConfirmCommand): EmailVerificationConfirmedResult
}
