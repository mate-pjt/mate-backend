package kr.co.mate.mate_api.adapter.input.web.adminaccount

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.application.port.input.adminaccount.AdminAccountUseCase
import kr.co.mate.mate_api.application.port.input.adminaccount.CreateAdminAccountCommand
import kr.co.mate.mate_api.application.port.input.adminaccount.UpdateAdminAccountCommand
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.AdminPrincipal
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.time.OffsetDateTime

/** 관리자 계정을 추가할 때 받는 값이다. 이메일은 서버가 앞뒤 공백을 지우고 소문자로 바꿔 저장한다. */
data class CreateAdminAccountRequest(
    val email: String,
    val role: AdminRole,
)

/** 관리자 계정의 역할이나 사용 상태를 바꿀 때 받는 값이다. 보내지 않은 항목은 그대로 둔다. */
data class UpdateAdminAccountRequest(
    val role: AdminRole? = null,
    val status: AdminAccountStatus? = null,
)

/** 관리자 계정 한 건의 화면 표시 값이다. createdBy는 계정을 추가한 인증 주체의 이름이다. */
data class AdminAccountResponse(
    val id: Long,
    val email: String,
    val role: AdminRole,
    val status: AdminAccountStatus,
    val createdBy: String,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

/** 관리자 계정 전체 목록이다. 추가된 순서로 정렬하며 페이지를 나누지 않는다. */
data class AdminAccountListResponse(
    val items: List<AdminAccountResponse>,
)

/** 관리자 화면 로그인 허용 목록을 조회하고 계정을 추가·변경한다. 내부 관리자 토큰이나 최고 관리자 세션으로 호출할 수 있다. */
@Tag(name = "관리자 계정 관리", description = "관리자 화면에 로그인할 운영자 계정을 추가하고 역할과 사용 상태를 바꿉니다.")
@RestController
@RequestMapping("/api/v1/admin/admin-accounts")
class AdminAccountController(
    private val accounts: AdminAccountUseCase,
    private val actors: AdminRequestActorResolver,
    private val internalApi: InternalApiProperties,
) {
    /**
     * 관리자 계정 요청을 처리하기 전에, 내부 토큰으로 온 요청이면 실제 내부 인증 토큰이 설정되어 있는지 확인한다.
     *
     * 다른 내부 API의 토큰 없는 로컬 편의 모드로 관리자 계정을 만들 수 없게 막는다.
     * 요청 토큰의 일치 여부는 기존 내부 보안 필터가, 최고 관리자 세션은 관리자 세션 필터와 권한 규칙이 검사한다.
     * @param authentication 보안 필터가 확인한 인증 주체
     * @throws MateException 관리자 세션이 아니고 내부 인증 토큰이 설정되지 않은 경우
     */
    @ModelAttribute
    fun requireConfiguredAuthentication(authentication: Authentication) {
        if (authentication.principal !is AdminPrincipal && internalApi.ingestionToken.isBlank()) {
            throw MateException(GlobalErrorCode.UNAUTHORIZED)
        }
    }

    /**
     * 사용 중지된 계정을 포함한 관리자 계정 전체를 내려준다.
     * @return 추가된 순서의 계정 목록
     */
    @Operation(summary = "관리자 계정 목록", description = "사용 중지된 계정을 포함한 모든 관리자 계정을 추가된 순서(id 오름차순)로 조회합니다.")
    @ApiResponse(responseCode = "200", description = "관리자 계정 목록")
    @GetMapping
    fun list(): ResponseEntity<CommonResponse<AdminAccountListResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(AdminAccountListResponse(accounts.list().map { it.toResponse() })))

    /**
     * 관리자 계정을 ACTIVE 상태로 추가한다.
     * @param request 운영자 Google 이메일과 역할
     * @param authentication 내부 관리자 경계가 확인한 인증 주체
     * @return 새 계정 201과 그 계정 경로를 담은 Location
     */
    @Operation(
        summary = "관리자 계정 추가",
        description = "운영자 Google 이메일을 사용 중(ACTIVE) 관리자 계정으로 추가합니다. 이메일은 앞뒤 공백을 지우고 소문자로 저장합니다.",
    )
    @ApiResponse(responseCode = "201", description = "추가한 관리자 계정")
    @ApiResponse(responseCode = "400", description = "이메일 형식이 틀리거나 역할이 없음")
    @ApiResponse(responseCode = "409", description = "이미 등록된 이메일(ADMIN_ACCOUNT_EMAIL_DUPLICATED)")
    @PostMapping
    fun create(
        @RequestBody request: CreateAdminAccountRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminAccountResponse>> {
        val created = accounts.create(CreateAdminAccountCommand(request.email, request.role, actor(authentication))).toResponse()
        return ResponseEntity
            .created(URI.create("/api/v1/admin/admin-accounts/${created.id}"))
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(created))
    }

    /**
     * 관리자 계정의 역할이나 사용 상태를 바꾼다. 현재 값과 같으면 아무것도 바꾸지 않는다.
     * @param id 바꿀 관리자 계정 ID
     * @param request 바꿀 역할과 사용 상태. 둘 중 하나 이상 필요하다
     * @param authentication 내부 관리자 경계가 확인한 인증 주체
     * @return 변경 뒤 계정
     */
    @Operation(
        summary = "관리자 계정 변경",
        description = "역할(role)이나 사용 상태(status)를 바꿉니다. 둘 중 하나 이상 보내야 합니다. 사용 중인 최고 관리자가 한 명도 남지 않게 되는 변경은 거절합니다.",
    )
    @ApiResponse(responseCode = "200", description = "변경 뒤 관리자 계정")
    @ApiResponse(responseCode = "400", description = "role과 status가 모두 없음")
    @ApiResponse(responseCode = "404", description = "존재하지 않는 관리자 계정(ADMIN_ACCOUNT_NOT_FOUND)")
    @ApiResponse(responseCode = "409", description = "마지막 사용 중 최고 관리자를 내리거나 막으려 함(ADMIN_ACCOUNT_LAST_SUPER_ADMIN)")
    @PatchMapping("/{id}")
    fun update(
        @PathVariable id: Long,
        @RequestBody request: UpdateAdminAccountRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminAccountResponse>> {
        val updated = accounts.update(UpdateAdminAccountCommand(id, request.role, request.status, actor(authentication)))
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(updated.toResponse()))
    }

    private fun actor(authentication: Authentication): String = actors.resolve(authentication).principal

    private fun AdminAccount.toResponse(): AdminAccountResponse =
        AdminAccountResponse(id, email, role, status, createdBy, createdAt, updatedAt)
}
