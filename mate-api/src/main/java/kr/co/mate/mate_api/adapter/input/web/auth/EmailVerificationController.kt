package kr.co.mate.mate_api.adapter.input.web.auth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.auth.request.EmailVerificationConfirmRequest
import kr.co.mate.mate_api.adapter.input.web.auth.request.EmailVerificationRequest
import kr.co.mate.mate_api.adapter.input.web.auth.response.EmailVerificationConfirmedResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.EmailVerificationIssuedResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationResendCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** 고객 이메일 인증번호 발급·재발송·확인 API다. */
@RestController
@RequestMapping("/api/v1/auth/email-verifications")
@Tag(name = "이메일 인증 API", description = "가입 전 인증번호 발송·재발송·확인 API")
class EmailVerificationController(
    private val useCase: EmailVerificationUseCase,
    private val clientIpResolver: ClientIpResolver,
) {
    /** 정규화된 이메일과 요청 IP를 전달해 새 인증번호 발송을 시작한다. */
    @Operation(summary = "이메일 인증번호 발송", description = "가입할 이메일로 4자리 인증번호를 발송한다.")
    @ApiResponses(
        ApiResponse(responseCode = "409", description = "이미 가입된 이메일"),
        ApiResponse(responseCode = "429", description = "이메일 또는 IP 발송 제한 초과"),
        ApiResponse(responseCode = "503", description = "인증 이메일 발송 실패"),
    )
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun request(
        @Valid @RequestBody request: EmailVerificationRequest,
        servletRequest: HttpServletRequest,
    ): ResponseEntity<CommonResponse<EmailVerificationIssuedResponse>> =
        ResponseEntity
            .status(HttpStatus.CREATED)
            .body(CommonResponse.success(useCase.request(request.toCommand(clientIpResolver.resolve(servletRequest))).toResponse()))

    /** 기존 인증 ID가 가리키는 이메일에 새 인증번호를 발송한다. */
    @Operation(summary = "이메일 인증번호 재발송", description = "기존 인증 요청의 이메일로 새 인증번호를 발송한다.")
    @ApiResponses(
        ApiResponse(responseCode = "400", description = "유효하지 않은 인증 요청"),
        ApiResponse(responseCode = "409", description = "이미 가입됐거나 완료된 인증"),
        ApiResponse(responseCode = "410", description = "만료된 인증 요청"),
        ApiResponse(responseCode = "429", description = "이메일 또는 IP 발송 제한 초과"),
        ApiResponse(responseCode = "503", description = "인증 이메일 발송 실패"),
    )
    @PostMapping("/{verificationId}/resend", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun resend(
        @PathVariable verificationId: UUID,
        servletRequest: HttpServletRequest,
    ): ResponseEntity<CommonResponse<EmailVerificationIssuedResponse>> =
        ResponseEntity
            .status(HttpStatus.CREATED)
            .body(
                CommonResponse.success(
                    useCase
                        .resend(EmailVerificationResendCommand(verificationId, clientIpResolver.resolve(servletRequest)))
                        .toResponse(),
                ),
            )

    /** 네 자리 인증번호를 확인하고 가입에 한 번 사용할 signup token을 반환한다. */
    @Operation(summary = "이메일 인증번호 확인", description = "4자리 인증번호를 확인하고 일회용 가입 토큰을 발급한다.")
    @ApiResponses(
        ApiResponse(responseCode = "400", description = "유효하지 않은 인증 요청 또는 인증번호"),
        ApiResponse(responseCode = "409", description = "이미 가입됐거나 완료된 인증"),
        ApiResponse(responseCode = "410", description = "만료된 인증 요청"),
        ApiResponse(responseCode = "429", description = "IP 확인 제한 초과 또는 잠긴 인증"),
    )
    @PostMapping(
        "/{verificationId}/confirm",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun confirm(
        @PathVariable verificationId: UUID,
        @Valid @RequestBody request: EmailVerificationConfirmRequest,
        servletRequest: HttpServletRequest,
    ): ResponseEntity<CommonResponse<EmailVerificationConfirmedResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                useCase.confirm(request.toCommand(verificationId, clientIpResolver.resolve(servletRequest))).toResponse(),
            ),
        )
}
