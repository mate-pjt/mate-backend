package kr.co.mate.mate_api.adapter.input.web.matchedbidemail

import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.GetMatchedBidEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailSettingResult
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 로그인 사용자의 맞춤 공고 이메일 수신 여부를 HTTP200/CommonResponse로 제공한다. */
@RestController
@RequestMapping("/api/v1/me/matched-bid-notice-email-settings", produces = [MediaType.APPLICATION_JSON_VALUE])
class MatchedBidEmailSettingController(
    private val getSetting: GetMatchedBidEmailSettingUseCase,
    private val changeSetting: ChangeMatchedBidEmailSettingUseCase,
) {
    /**
     * 인증 principal을 설정 조회에 전달한다.
     * @param principal 기존 인증 경계가 확인한 본인 계정
     * @return 캐시하지 않는 HTTP200 응답. enabled=false는 수신 OFF다.
     */
    @GetMapping
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<MatchedBidEmailSettingResponse>> = ok(getSetting.get(principal.accountId))

    /**
     * JSON boolean 선택을 본인 계정의 변경 명령으로 전달한다.
     * @param principal 기존 인증 경계가 확인한 본인 계정
     * @param request boolean 토큰 검증을 마친 수신 선택
     * @return 캐시하지 않는 HTTP200 응답. enabled=false는 변경 후 OFF다.
     */
    @PatchMapping(consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun change(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestBody request: ChangeMatchedBidEmailSettingRequest,
    ): ResponseEntity<CommonResponse<MatchedBidEmailSettingResponse>> =
        ok(changeSetting.change(ChangeMatchedBidEmailSettingCommand(principal.accountId, request.enabled)))

    private fun ok(result: MatchedBidEmailSettingResult): ResponseEntity<CommonResponse<MatchedBidEmailSettingResponse>> {
        val response = MatchedBidEmailSettingResponse(result.enabled, result.changedAt)
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(response))
    }
}
