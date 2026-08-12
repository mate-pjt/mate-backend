package kr.co.mate.mate_api.application.port.out.auth.result

import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import java.time.OffsetDateTime
import java.util.UUID

/** DB에서 조회한 Account 로그인 session과 폐기 이력이다. */
data class AccountLoginSessionRecord(
    val id: UUID,
    val accountId: Long,
    val clientType: AuthClientType,
    val refreshTokenDigest: String?,
    val refreshExpiresAt: OffsetDateTime,
    val lastRefreshedAt: OffsetDateTime,
    val revokedAt: OffsetDateTime?,
    val revokeReason: AccountLoginSessionRevokeReason?,
    val replacedBySessionId: UUID?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    /** DB에서 읽은 refresh credential digest가 session record logging에 노출되지 않게 한다. */
    override fun toString(): String =
        "AccountLoginSessionRecord(" +
            "id=$id, accountId=$accountId, clientType=$clientType, " +
            "refreshTokenDigest=[REDACTED], refreshExpiresAt=$refreshExpiresAt, " +
            "lastRefreshedAt=$lastRefreshedAt, revokedAt=$revokedAt, revokeReason=$revokeReason, " +
            "replacedBySessionId=$replacedBySessionId, createdAt=$createdAt, updatedAt=$updatedAt)"
}
