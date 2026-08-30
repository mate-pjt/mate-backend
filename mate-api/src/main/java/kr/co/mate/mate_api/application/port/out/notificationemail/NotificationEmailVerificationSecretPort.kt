package kr.co.mate.mate_api.application.port.out.notificationemail

import kr.co.mate.mate_api.domain.common.vo.Email
import java.util.UUID

/** 메일로 보낼 네 자리 인증번호를 만들고 제출값을 저장된 HMAC 검증값과 비교한다. */
interface NotificationEmailVerificationSecretPort {
    /** challenge ID와 정규화 이메일에 묶인 새 인증번호와 HMAC 검증값을 만든다. */
    fun generate(
        verificationId: UUID,
        email: Email,
    ): GeneratedNotificationEmailVerificationCode

    /** 사용자가 제출한 코드가 같은 challenge와 이메일에 발급됐는지 확인한다. */
    fun matches(
        verificationId: UUID,
        email: Email,
        submittedCode: String,
        expectedDigest: String,
    ): Boolean
}

/** 메일 발송에만 쓸 인증번호 원문과 DB에 저장할 HMAC 검증값을 함께 전달한다. */
class GeneratedNotificationEmailVerificationCode(
    val value: String,
    val digest: String,
) {
    /** 네 자리 인증번호와 HMAC 검증값이 기본 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String = "GeneratedNotificationEmailVerificationCode(secrets=[REDACTED])"
}
