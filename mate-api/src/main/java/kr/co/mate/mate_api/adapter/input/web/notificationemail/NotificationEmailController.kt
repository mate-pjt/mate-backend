package kr.co.mate.mate_api.adapter.input.web.notificationemail

import io.swagger.v3.oas.annotations.Operation
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.notificationemail.ChangeNotificationEmailRecipientCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.ChangeNotificationEmailRecipientUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.ConfirmNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.ConfirmNotificationEmailVerificationUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.GetNotificationEmailSettingCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.GetNotificationEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.NotificationEmailSettingResult
import kr.co.mate.mate_api.application.port.input.notificationemail.NotificationEmailVerificationResult
import kr.co.mate.mate_api.application.port.input.notificationemail.ResendNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.ResendNotificationEmailVerificationUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.StartNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.StartNotificationEmailVerificationUseCase
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime
import java.util.UUID

/** 로그인 사용자의 알림 수신 이메일 설정과 대체 이메일 인증 HTTP 계약을 제공한다. */
@RestController
@RequestMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
class NotificationEmailController(
    private val getSetting: GetNotificationEmailSettingUseCase,
    private val changeRecipient: ChangeNotificationEmailRecipientUseCase,
    private val startVerification: StartNotificationEmailVerificationUseCase,
    private val resendVerification: ResendNotificationEmailVerificationUseCase,
    private val confirmVerification: ConfirmNotificationEmailVerificationUseCase,
) {
    @GetMapping(SETTING_PATH)
    @Operation(summary = "알림 수신 이메일 설정 조회")
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<NotificationEmailSettingResponse>> =
        ok(getSetting.get(GetNotificationEmailSettingCommand(principal.accountId)).toResponse())

    @PatchMapping(SETTING_PATH, consumes = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(summary = "알림 수신 이메일 전환")
    fun change(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @Valid @RequestBody request: ChangeNotificationEmailRecipientRequest,
    ): ResponseEntity<CommonResponse<NotificationEmailSettingResponse>> =
        ok(
            changeRecipient
                .change(ChangeNotificationEmailRecipientCommand(principal.accountId, request.recipientType))
                .toResponse(),
        )

    @PostMapping(VERIFICATION_PATH, consumes = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(summary = "대체 이메일 인증 시작")
    fun start(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @Valid @RequestBody request: StartNotificationEmailVerificationRequest,
    ): ResponseEntity<CommonResponse<NotificationEmailVerificationResponse>> =
        ok(
            startVerification
                .start(StartNotificationEmailVerificationCommand(principal.accountId, Email.of(request.email)))
                .toResponse(),
        )

    @PostMapping("$VERIFICATION_PATH/{verificationId}/resend")
    @Operation(summary = "대체 이메일 인증번호 재전송")
    fun resend(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable verificationId: UUID,
    ): ResponseEntity<CommonResponse<NotificationEmailVerificationResponse>> =
        ok(
            resendVerification
                .resend(ResendNotificationEmailVerificationCommand(principal.accountId, verificationId))
                .toResponse(),
        )

    @PostMapping("$VERIFICATION_PATH/{verificationId}/confirm", consumes = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(summary = "대체 이메일 인증 확인")
    fun confirm(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable verificationId: UUID,
        @Valid @RequestBody request: ConfirmNotificationEmailVerificationRequest,
    ): ResponseEntity<CommonResponse<NotificationEmailSettingResponse>> =
        ok(
            confirmVerification
                .confirm(ConfirmNotificationEmailVerificationCommand(principal.accountId, verificationId, request.code))
                .toResponse(),
        )

    private fun <T> ok(body: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(body))

    private companion object {
        const val SETTING_PATH = "/api/v1/me/notification-email-settings"
        const val VERIFICATION_PATH = "/api/v1/me/notification-email-verifications"
    }
}

data class ChangeNotificationEmailRecipientRequest(
    val recipientType: NotificationEmailRecipientType,
)

data class StartNotificationEmailVerificationRequest(
    @field:NotBlank
    @field:Size(max = 254)
    val email: String,
) {
    override fun toString(): String = "StartNotificationEmailVerificationRequest(email=[REDACTED])"
}

data class ConfirmNotificationEmailVerificationRequest(
    @field:Pattern(regexp = "[0-9]{4}")
    val code: String,
) {
    override fun toString(): String = "ConfirmNotificationEmailVerificationRequest(code=[REDACTED])"
}

data class NotificationEmailSettingResponse(
    val signupEmail: String,
    val alternateEmail: String?,
    val recipientType: NotificationEmailRecipientType,
    val recipientEmail: String,
) {
    override fun toString(): String = "NotificationEmailSettingResponse(recipientType=$recipientType, emails=[REDACTED])"
}

data class NotificationEmailVerificationResponse(
    val verificationId: UUID,
    val expiresAt: OffsetDateTime,
    val resendAvailableAt: OffsetDateTime,
)

private fun NotificationEmailSettingResult.toResponse() =
    NotificationEmailSettingResponse(signupEmail.value, alternateEmail?.value, recipientType, recipientEmail.value)

private fun NotificationEmailVerificationResult.toResponse() =
    NotificationEmailVerificationResponse(verificationId, expiresAt, resendAvailableAt)
