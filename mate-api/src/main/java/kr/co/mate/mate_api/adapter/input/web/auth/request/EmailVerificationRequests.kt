package kr.co.mate.mate_api.adapter.input.web.auth.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationConfirmCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationRequestCommand
import kr.co.mate.mate_api.domain.common.vo.Email
import java.util.UUID

/** 최초 이메일 인증 발송에 사용할 이메일을 받는 요청이다. */
data class EmailVerificationRequest(
    @field:NotBlank
    @field:Size(max = 100)
    val email: String,
) {
    /** 웹 요청의 IP와 정규화된 이메일을 application command로 변환한다. */
    fun toCommand(clientIp: String) = EmailVerificationRequestCommand(Email.of(email), clientIp)
}

/** 앞자리 0을 보존하는 정확히 네 자리 인증번호 확인 요청이다. */
data class EmailVerificationConfirmRequest(
    @field:Pattern(regexp = "\\d{4}")
    val code: String,
) {
    /** path의 인증 ID와 요청 IP를 인증번호 확인 command에 결합한다. */
    fun toCommand(
        verificationId: UUID,
        clientIp: String,
    ) = EmailVerificationConfirmCommand(verificationId, code, clientIp)
}
