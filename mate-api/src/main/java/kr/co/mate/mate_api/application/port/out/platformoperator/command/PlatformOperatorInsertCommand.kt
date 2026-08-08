package kr.co.mate.mate_api.application.port.out.platformoperator.command

import java.time.OffsetDateTime

data class PlatformOperatorInsertCommand(
    val loginId: String,
    val passwordHash: String,
    val name: String,
    val createdAt: OffsetDateTime,
)
