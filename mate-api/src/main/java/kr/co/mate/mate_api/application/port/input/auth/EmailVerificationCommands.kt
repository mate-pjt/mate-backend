package kr.co.mate.mate_api.application.port.input.auth

import kr.co.mate.mate_api.domain.common.vo.Email
import java.util.UUID

/** 최초 인증번호 발송에 사용할 정규화된 이메일과 요청 횟수를 집계할 IP다. */
data class EmailVerificationRequestCommand(
    val email: Email,
    val clientIp: String,
)

/** 재발송할 인증 요청 ID와 요청 횟수를 집계할 IP다. */
data class EmailVerificationResendCommand(
    val verificationId: UUID,
    val clientIp: String,
)

/** 인증번호 확인 대상, 네 자리 원문, 실패 제한을 적용할 IP다. */
data class EmailVerificationConfirmCommand(
    val verificationId: UUID,
    val code: String,
    val clientIp: String,
)
