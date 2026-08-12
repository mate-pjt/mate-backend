package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedVerificationCode
import kr.co.mate.mate_api.domain.common.vo.Email

/** SMTP adapter에 인증번호 메일 발송을 위임한다. */
interface VerificationMailPort {
    /** 수신 이메일로 인증번호 원문을 보내며 실패하면 예외로 발송 실패를 알린다. */
    fun sendVerificationCode(
        email: Email,
        code: GeneratedVerificationCode,
    )
}
