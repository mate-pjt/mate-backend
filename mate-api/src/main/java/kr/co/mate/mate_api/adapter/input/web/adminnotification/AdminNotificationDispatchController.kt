package kr.co.mate.mate_api.adapter.input.web.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRetryUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.ConfirmAdminNotificationCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.RetryAdminNotificationCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplateReference
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.net.URI

/** 확정/재처리 JSON과 신뢰 actor를 연결하고 commit된 접수의 HTTP 상태를 선택한다. */
@RestController
@RequestMapping("/api/v1/admin/notification-dispatches")
class AdminNotificationDispatchController(
    private val dispatches: AdminNotificationDispatchUseCase,
    private val retries: AdminNotificationRetryUseCase,
    private val actors: AdminRequestActorResolver,
) {
    /**
     * 최종 문구와 명단을 접수하도록 전달한다.
     * @param request UUID 키·대상·필수 문구·선택 출처 JSON
     * @param authentication 기존 보안이 확인한 주체
     * @return 새 접수는 commit 뒤 202와 상세 Location, 재전송은 200. 전달 완료를 뜻하지 않는다.
     */
    @PostMapping
    fun confirm(
        @RequestBody request: ConfirmAdminNotificationRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminNotificationDispatchResponse>> {
        val actor = actors.resolve(authentication)
        val result =
            dispatches.confirm(
                ConfirmAdminNotificationCommand(
                    request.requestKey,
                    AdminNotificationTarget(request.target.type, request.target.companyId, request.target.accountId),
                    AdminNotificationContent(request.content.title, request.content.body, request.content.actionPath),
                    reference(request.templateReference),
                    AdminNotificationActor(actor.principal, actor.operatorId),
                ),
            )
        // application 프록시가 commit에 성공해 반환한 뒤에만 접수 응답을 만든다.
        return ResponseEntity
            .status(if (result.newAcceptance) HttpStatus.ACCEPTED else HttpStatus.OK)
            .location(URI.create("/api/v1/admin/notification-dispatches/${result.dispatch.summary.dispatchId}"))
            .body(CommonResponse.success(result.dispatch.response()))
    }

    /**
     * 실패 대상 재처리 JSON을 binding한다.
     * @param dispatchId 경로의 발송 ID
     * @param request UUID 키와 필수 기대 버전
     * @param authentication 기존 보안이 확인한 주체
     * @return 새 접수 202와 상세 Location 또는 기존 재처리 결과 200
     */
    @PostMapping("/{dispatchId}/retries")
    fun retry(
        @PathVariable dispatchId: Long,
        @RequestBody request: RetryAdminNotificationRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminNotificationRetryResponse>> {
        val actor = actors.resolve(authentication)
        val result =
            retries.retry(
                RetryAdminNotificationCommand(
                    dispatchId,
                    request.requestKey,
                    request.expectedRevision,
                    AdminNotificationActor(actor.principal, actor.operatorId),
                ),
            )
        return ResponseEntity
            .status(if (result.newAcceptance) HttpStatus.ACCEPTED else HttpStatus.OK)
            .location(URI.create("/api/v1/admin/notification-dispatches/${result.retry.dispatchId}"))
            .body(CommonResponse.success(result.retry.response()))
    }

    /** 출처 필드가 둘 다 없으면 직접 작성으로 변환하고 한쪽만 있으면 입력 오류로 거부한다. */
    private fun reference(request: AdminNotificationTemplateReferenceRequest?): AdminNotificationTemplateReference? {
        if (request == null || (request.templateId == null && request.expectedRevision == null)) return null
        return AdminNotificationTemplateReference(
            request.templateId ?: throw MateException(AdminNotificationErrorCode.INVALID_INPUT),
            request.expectedRevision ?: throw MateException(AdminNotificationErrorCode.INVALID_INPUT),
        )
    }
}
