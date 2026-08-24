package kr.co.mate.mate_api.application.port.out.auth.command

import java.time.OffsetDateTime

/** 한 cleanup batch가 사용할 동일 시각과 거래·session 보존 cutoff, 작업별 최대 처리량이다. */
data class AuthCleanupBatchCommand(
    val now: OffsetDateTime,
    val oauthRetentionCutoff: OffsetDateTime,
    val socialSignupRetentionCutoff: OffsetDateTime,
    val sessionRetentionCutoff: OffsetDateTime,
    val batchSize: Int,
)
