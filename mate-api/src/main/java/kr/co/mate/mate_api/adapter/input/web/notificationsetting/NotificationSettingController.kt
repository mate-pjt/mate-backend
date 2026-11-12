package kr.co.mate.mate_api.adapter.input.web.notificationsetting

import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSetting
import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSettingUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode

/** 인증 계정의 상세 알림 및 야간 선택을 제공한다. */
@RestController
@RequestMapping("/api/v1/me/notification-settings", produces = [MediaType.APPLICATION_JSON_VALUE])
class NotificationSettingController(
    private val settings: NotificationSettingUseCase,
) {
    /** @param principal 인증된 설정 소유자
     * @return 현재 선택과 캐시 금지 응답
     */
    @GetMapping
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<NotificationSetting>> = ok(settings.get(principal.accountId))

    /** @param principal 인증된 설정 소유자
     * @param body 변경할 설정의 JSON boolean 값
     * @return 변경 후 선택과 캐시 금지 응답
     * @throws MateException 빈 요청이나 명시된 값이 boolean이 아닐 때
     */
    @PatchMapping(consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun change(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestBody body: JsonNode,
    ): ResponseEntity<CommonResponse<NotificationSetting>> {
        if (!body.isObject) invalid()
        val detail = booleanField(body, "detailAlertsEnabled")
        val night = booleanField(body, "nightAlertsEnabled")
        if (detail == null && night == null) invalid()
        return ok(settings.change(principal.accountId, detail, night))
    }

    /** 누락은 변경하지 않으며 명시된 null·문자열·숫자는 거절한다. */
    private fun booleanField(
        body: JsonNode,
        name: String,
    ): Boolean? {
        if (!body.has(name)) return null
        val value = body.get(name) ?: invalid()
        if (!value.isBoolean) invalid()
        return value.booleanValue()
    }

    private fun invalid(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "알림 설정은 JSON boolean이어야 합니다.")

    private fun ok(setting: NotificationSetting): ResponseEntity<CommonResponse<NotificationSetting>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(setting))
}
