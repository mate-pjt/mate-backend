package kr.co.mate.mate_api.application.port.out.auth.result

import java.util.UUID

/** 서명과 전체 claim 계약을 통과한 access JWT의 안전한 식별 claim이다. */
data class VerifiedAccessTokenClaims(
    val accountId: Long,
    val loginSessionId: UUID,
    val accessTokenId: UUID,
)
