package kr.co.mate.mate_api.application.port.out.platformoperator.result

import java.time.OffsetDateTime

data class PlatformOperatorRecord(
    val id: Long,
    val loginId: String,
    val passwordHash: String,
    val name: String,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)
