package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.domain.auth.entity.AccountLoginSession
import java.time.OffsetDateTime
import java.util.UUID

/** 저장된 WEB session을 회전·폐기 전이를 검증하는 도메인 객체로 복원한다. */
internal fun AccountLoginSessionRecord.toDomain(): AccountLoginSession =
    AccountLoginSession(
        accountId = accountId,
        clientType = clientType,
        refreshTokenDigest = refreshTokenDigest,
        refreshExpiresAt = refreshExpiresAt,
        lastRefreshedAt = lastRefreshedAt,
        revokedAt = revokedAt,
        revokeReason = revokeReason,
        replacedBySessionId = replacedBySessionId,
        createdAt = createdAt,
    )

/** 회전·폐기한 session 도메인 값을 저장 명령으로 변환한다. */
internal fun AccountLoginSession.toUpdateCommand(
    id: UUID,
    updatedAt: OffsetDateTime,
): AccountLoginSessionUpdateCommand =
    AccountLoginSessionUpdateCommand(
        id = id,
        refreshTokenDigest = refreshTokenDigest,
        lastRefreshedAt = lastRefreshedAt,
        revokedAt = revokedAt,
        revokeReason = revokeReason,
        replacedBySessionId = replacedBySessionId,
        updatedAt = updatedAt,
    )
