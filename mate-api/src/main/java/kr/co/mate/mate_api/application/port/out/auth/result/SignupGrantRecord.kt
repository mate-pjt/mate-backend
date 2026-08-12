package kr.co.mate.mate_api.application.port.out.auth.result

import kr.co.mate.mate_api.domain.auth.enums.SignupGrantStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime
import java.util.UUID

/** DB에서 조회한 가입 권한의 소비·무효화 상태다. */
data class SignupGrantRecord(
    val id: UUID,
    val verificationChallengeId: UUID,
    val email: Email,
    val tokenDigest: String?,
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val consumedAt: OffsetDateTime?,
    val invalidatedAt: OffsetDateTime?,
    val status: SignupGrantStatus,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    /** DB에서 읽은 가입 토큰 digest가 record logging에 노출되지 않게 한다. */
    override fun toString(): String =
        "SignupGrantRecord(" +
            "id=$id, verificationChallengeId=$verificationChallengeId, email=$email, " +
            "tokenDigest=[REDACTED], issuedAt=$issuedAt, expiresAt=$expiresAt, " +
            "consumedAt=$consumedAt, invalidatedAt=$invalidatedAt, status=$status, " +
            "createdAt=$createdAt, updatedAt=$updatedAt)"
}
