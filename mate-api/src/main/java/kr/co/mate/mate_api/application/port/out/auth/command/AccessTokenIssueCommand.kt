package kr.co.mate.mate_api.application.port.out.auth.command

import java.time.OffsetDateTime
import java.util.UUID

/** Access JWT issuer에 계정·로그인 session 식별자와 transaction 기준 시각을 전달한다. */
data class AccessTokenIssueCommand(
    val accountId: Long,
    val loginSessionId: UUID,
    val issuedAt: OffsetDateTime,
)
