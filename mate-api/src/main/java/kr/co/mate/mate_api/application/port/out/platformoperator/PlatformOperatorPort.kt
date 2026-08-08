package kr.co.mate.mate_api.application.port.out.platformoperator

import kr.co.mate.mate_api.application.port.out.platformoperator.command.PlatformOperatorInsertCommand
import kr.co.mate.mate_api.application.port.out.platformoperator.result.PlatformOperatorRecord

interface PlatformOperatorPort {
    fun insert(command: PlatformOperatorInsertCommand): PlatformOperatorRecord

    fun findById(operatorId: Long): PlatformOperatorRecord?

    fun findByLoginId(loginId: String): PlatformOperatorRecord?
}
