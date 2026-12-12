package kr.co.mate.mate_api.adapter.input.web.account

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.application.port.input.account.WithdrawAccountUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode

/** 탈퇴 확인 화면의 동의와 입력 문구를 검증한다. */
@Tag(name = "계정 관리")
@RestController
class AccountWithdrawalController(
    private val withdrawal: WithdrawAccountUseCase,
) {
    /**
     * 로그인한 본인만 탈퇴한다. 요청 본문으로 다른 계정이나 세션을 지정할 수 없다.
     *
     * @param principal 인증한 계정과 로그인 세션
     * @param request 안내 확인 여부와 문구
     * @return 탈퇴와 모든 세션 폐기가 확정되면 성공
     */
    @Operation(summary = "회원 탈퇴", description = "본인의 개인 정보를 삭제하고 모든 메이트 로그인 세션과 회사 소속을 종료한다.")
    @PostMapping(
        "/api/v1/me/withdrawal",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun withdraw(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestBody request: JsonNode,
    ): ResponseEntity<CommonResponse<Unit>> {
        val acknowledged = request.path("acknowledged")
        val confirmation = request.path("confirmation")
        if (request.size() != 2 ||
            !acknowledged.isBoolean ||
            !acknowledged.booleanValue() ||
            !confirmation.isString ||
            confirmation.stringValue() != "확인했어요"
        ) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        withdrawal.withdraw(principal)
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success())
    }
}
