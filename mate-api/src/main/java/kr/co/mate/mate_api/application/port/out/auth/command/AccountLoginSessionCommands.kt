package kr.co.mate.mate_api.application.port.out.auth.command

import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import java.time.OffsetDateTime
import java.util.UUID

/** 신규 Account 로그인 session을 저장할 때 전달하는 값이다. */
data class AccountLoginSessionInsertCommand(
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
) {
    /** refresh credential digest가 신규 session command logging에 노출되지 않게 한다. */
    override fun toString(): String =
        "AccountLoginSessionInsertCommand(" +
            "id=$id, accountId=$accountId, clientType=$clientType, " +
            "refreshTokenDigest=[REDACTED], refreshExpiresAt=$refreshExpiresAt, " +
            "lastRefreshedAt=$lastRefreshedAt, revokedAt=$revokedAt, revokeReason=$revokeReason, " +
            "replacedBySessionId=$replacedBySessionId, createdAt=$createdAt)"
}

/** 잠근 로그인 session의 회전 또는 폐기를 DB에 반영할 때 전달하는 값이다. */
data class AccountLoginSessionUpdateCommand(
    val id: UUID,
    val refreshTokenDigest: String?,
    val lastRefreshedAt: OffsetDateTime,
    val revokedAt: OffsetDateTime?,
    val revokeReason: AccountLoginSessionRevokeReason?,
    val replacedBySessionId: UUID?,
    val updatedAt: OffsetDateTime,
) {
    /** 회전·폐기 command의 refresh credential digest를 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "AccountLoginSessionUpdateCommand(" +
            "id=$id, refreshTokenDigest=[REDACTED], lastRefreshedAt=$lastRefreshedAt, " +
            "revokedAt=$revokedAt, revokeReason=$revokeReason, " +
            "replacedBySessionId=$replacedBySessionId, updatedAt=$updatedAt)"
}
