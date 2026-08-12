package kr.co.mate.mate_api.application.port.out.auth.command

import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime
import java.util.UUID

/** 인증번호 확인 성공으로 생성한 가입 권한을 저장할 때 전달하는 값이다. */
data class SignupGrantInsertCommand(
    val id: UUID,
    val verificationChallengeId: UUID,
    val email: Email,
    val tokenDigest: String?,
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val consumedAt: OffsetDateTime?,
    val invalidatedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
) {
    /** 가입 토큰 digest가 command logging에 노출되지 않게 한다. */
    override fun toString(): String =
        "SignupGrantInsertCommand(" +
            "id=$id, verificationChallengeId=$verificationChallengeId, email=$email, " +
            "tokenDigest=[REDACTED], issuedAt=$issuedAt, expiresAt=$expiresAt, " +
            "consumedAt=$consumedAt, invalidatedAt=$invalidatedAt, createdAt=$createdAt)"
}

/** 잠근 가입 권한의 소비 또는 무효화를 DB에 반영할 때 전달하는 값이다. */
data class SignupGrantUpdateCommand(
    val id: UUID,
    val tokenDigest: String?,
    val consumedAt: OffsetDateTime?,
    val invalidatedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime,
) {
    /** 소비·무효화 update command의 가입 토큰 digest를 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "SignupGrantUpdateCommand(" +
            "id=$id, tokenDigest=[REDACTED], consumedAt=$consumedAt, " +
            "invalidatedAt=$invalidatedAt, updatedAt=$updatedAt)"
}
