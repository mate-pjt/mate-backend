package kr.co.mate.mate_api.application.service.appversion

import kr.co.mate.mate_api.application.port.input.appversion.UpdateWebAppVersionCommand
import kr.co.mate.mate_api.application.port.input.appversion.WebAppVersionResult
import kr.co.mate.mate_api.application.port.input.appversion.WebAppVersionUseCase
import kr.co.mate.mate_api.application.port.out.appversion.WebAppVersionPort
import kr.co.mate.mate_api.domain.appversion.WebAppVersions
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** DB에 저장된 웹 버전을 읽고, 관리자 값은 규칙 검사를 통과한 경우에만 한 번의 덮어쓰기로 저장한다. */
@Service
class WebAppVersionService(
    private val versions: WebAppVersionPort,
    private val clock: Clock,
) : WebAppVersionUseCase {
    override fun getWebAppVersion(): WebAppVersionResult = (versions.find() ?: WebAppVersions.NONE).toResult()

    override fun updateWebAppVersion(command: UpdateWebAppVersionCommand): WebAppVersionResult {
        // 형식과 최소·최신 순서를 먼저 확인해 틀린 값은 DB에 닿지 않게 한다.
        val updated = WebAppVersions.of(command.latestVersion, command.minimumVersion)
        versions.save(updated, OffsetDateTime.now(clock))
        return updated.toResult()
    }

    private fun WebAppVersions.toResult(): WebAppVersionResult = WebAppVersionResult(latest?.value, minimum?.value)
}
