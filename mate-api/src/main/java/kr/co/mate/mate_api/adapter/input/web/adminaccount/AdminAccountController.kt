package kr.co.mate.mate_api.adapter.input.web.adminaccount

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.application.port.input.adminaccount.AdminAccountUseCase
import kr.co.mate.mate_api.application.port.input.adminaccount.CreateAdminAccountCommand
import kr.co.mate.mate_api.application.port.input.adminaccount.IssueTemporaryPasswordCommand
import kr.co.mate.mate_api.application.port.input.adminaccount.UpdateAdminAccountCommand
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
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

/** 새로 발급한 임시 비밀번호다. 이 응답에서 한 번만 보여 주며 다시 조회할 수 없다. */
data class TemporaryPasswordResponse(
    val temporaryPassword: String,
    val expiresAt: OffsetDateTime,
) {
    /** 원문이 로그에 남지 않게 한다. */
    override fun toString(): String = "TemporaryPasswordResponse(temporaryPassword=[REDACTED], expiresAt=$expiresAt)"
}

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
) {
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
     * @param request 운영자 이메일(로그인 아이디)과 역할
     * @param authentication 내부 관리자 경계가 확인한 인증 주체
     * @return 새 계정 201과 그 계정 경로를 담은 Location
     */
    @Operation(
        summary = "관리자 계정 추가",
        description = "운영자 이메일을 사용 중(ACTIVE) 관리자 계정으로 추가합니다. 이메일은 로그인 아이디이며 앞뒤 공백을 지우고 소문자로 저장합니다. 로그인하려면 임시 비밀번호를 발급해야 합니다.",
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

    /**
     * 관리자 계정에 새 임시 비밀번호를 발급한다. 그 계정의 열린 로그인은 모두 끝나고, 실패 잠금도 풀린다.
     * @param id 대상 관리자 계정 ID
     * @param authentication 내부 관리자 경계가 확인한 인증 주체
     * @return 임시 비밀번호 원문(16자)과 만료 시각. 캐시하지 않게 no-store로 준다
     */
    @Operation(
        summary = "임시 비밀번호 발급",
        description =
            "관리자 계정에 24시간 동안 쓸 수 있는 임시 비밀번호(16자)를 발급합니다. 응답에서 한 번만 보여 주고 다시 조회할 수 없습니다. " +
                "앞의 비밀번호는 더 이상 맞지 않고, 그 계정의 열린 로그인은 모두 끝나며, 실패 잠금도 풀립니다. 첫 로그인 때 새 비밀번호로 바꿔야 합니다.",
    )
    @ApiResponse(responseCode = "200", description = "발급한 임시 비밀번호와 만료 시각")
    @ApiResponse(responseCode = "404", description = "존재하지 않는 관리자 계정(ADMIN_ACCOUNT_NOT_FOUND)")
    @PostMapping("/{id}/temporary-password")
    fun issueTemporaryPassword(
        @PathVariable id: Long,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<TemporaryPasswordResponse>> {
        val issued = accounts.issueTemporaryPassword(IssueTemporaryPasswordCommand(id, actor(authentication)))
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(TemporaryPasswordResponse(issued.temporaryPassword, issued.expiresAt)))
    }

    private fun actor(authentication: Authentication): String = actors.resolve(authentication).principal

    private fun AdminAccount.toResponse(): AdminAccountResponse =
        AdminAccountResponse(id, email, role, status, createdBy, createdAt, updatedAt)
}
