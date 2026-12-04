package kr.co.mate.mate_api.adapter.input.web.appversion

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.application.port.input.appversion.UpdateWebAppVersionCommand
import kr.co.mate.mate_api.application.port.input.appversion.WebAppVersionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 관리자가 웹 최신·최소 지원 버전을 바꾸는 요청 본문이다. 두 값 모두 보내며 null은 미설정으로 되돌린다. */
@Schema(description = "웹 버전 변경 요청")
data class WebAppVersionUpdateRequest(
    @field:Schema(description = "최신 웹 버전. 숫자 1~3마디. null이면 미설정", example = "1.2.0", nullable = true)
    val latestVersion: String?,
    @field:Schema(description = "최소 지원 웹 버전. 숫자 1~3마디이며 최신 버전보다 높을 수 없다. null이면 미설정", example = "1.0.0", nullable = true)
    val minimumVersion: String?,
)

/** 관리자 경로 전체에 걸린 기존 내부 관리자 토큰 보안 아래에서 웹 버전 값을 바꾼다. 업무 오류의 HTTP 변환은 전역 처리기가 맡는다. */
@Tag(name = "관리자 · 앱 버전", description = "웹 화면이 비교할 최신·최소 지원 버전을 바꿉니다.")
@RestController
@RequestMapping("/api/v1/admin/app-versions")
class AdminWebAppVersionController(
    private val useCase: WebAppVersionUseCase,
) {
    /**
     * 웹 버전 두 값을 요청 본문으로 통째로 바꾼다. 서버 설정 변경이나 재시작 없이 공개 조회에 바로 반영된다.
     * @param request 새 최신·최소 지원 버전
     * @return HTTP 200과 저장한 뒤의 버전 정보
     */
    @Operation(summary = "웹 버전 변경", description = "최신 웹 버전과 최소 지원 웹 버전을 저장합니다. null은 미설정으로 되돌립니다.")
    @ApiResponse(responseCode = "200", description = "저장한 웹 버전")
    @ApiResponse(responseCode = "400", description = "버전 형식이 틀리거나(APV001) 최소 지원 버전이 최신보다 높음(APV002)")
    @PutMapping("/web")
    fun updateWebAppVersion(
        @RequestBody request: WebAppVersionUpdateRequest,
    ): ResponseEntity<CommonResponse<WebAppVersionResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                useCase.updateWebAppVersion(UpdateWebAppVersionCommand(request.latestVersion, request.minimumVersion)).toResponse(),
            ),
        )
}
