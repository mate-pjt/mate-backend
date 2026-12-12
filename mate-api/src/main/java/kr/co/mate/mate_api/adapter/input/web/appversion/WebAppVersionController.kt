package kr.co.mate.mate_api.adapter.input.web.appversion

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.application.port.input.appversion.WebAppVersionResult
import kr.co.mate.mate_api.application.port.input.appversion.WebAppVersionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 웹 화면이 버전 안내에 쓸 최신·최소 지원 웹 버전을 제공한다. */
@Tag(name = "앱 버전 조회 API", description = "화면이 자기 빌드 버전과 비교할 최신·최소 지원 버전을 조회한다.")
@RestController
@RequestMapping("/api/v1/app-versions")
class WebAppVersionController(
    private val useCase: WebAppVersionUseCase,
) {
    /** 관리자가 저장한 웹 버전을 공개 응답으로 반환한다. 정하지 않은 값은 null로 내려간다. */
    @Operation(summary = "웹 버전 조회", description = "최신 웹 버전과 최소 지원 웹 버전을 조회한다.")
    @GetMapping("/web", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getWebAppVersion(): ResponseEntity<CommonResponse<WebAppVersionResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getWebAppVersion().toResponse()))
}

/** 웹 버전 조회·관리자 저장 응답이다. 각 값이 null이면 아직 정하지 않은 것이다. */
@Schema(description = "웹 버전 정보")
data class WebAppVersionResponse(
    @field:Schema(description = "최신 웹 버전. 정하지 않았으면 null", example = "1.2.0", nullable = true)
    val latestVersion: String?,
    @field:Schema(description = "최소 지원 웹 버전. 정하지 않았으면 null", example = "1.0.0", nullable = true)
    val minimumVersion: String?,
)

internal fun WebAppVersionResult.toResponse(): WebAppVersionResponse =
    WebAppVersionResponse(latestVersion = latestVersion, minimumVersion = minimumVersion)
