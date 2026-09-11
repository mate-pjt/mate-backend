package kr.co.mate.mate_api.adapter.input.web.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchQueryUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRecipientPageQuery
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationDispatchStatus
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationRecipientStatus
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 저장 이력·상세·명단 cursor 요청의 HTTP binding만 담당한다. */
@RestController
@RequestMapping("/api/v1/admin/notification-dispatches")
class AdminNotificationDispatchQueryController(
    private val queries: AdminNotificationDispatchQueryUseCase,
) {
    /**
     * 발송 요약 페이지를 읽는다.
     * @param status 선택 상태 이름. 생략하면 모든 상태
     * @param page 0부터 시작하는 페이지
     * @param size 기본 20인 페이지 크기
     * @return HTTP 200, 본문과 명단 없는 요약 목록
     * @throws MateException 알 수 없는 상태 이름은 C001
     */
    @GetMapping
    fun list(
        @RequestParam(required = false) status: String?,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<AdminNotificationPageResponse<AdminNotificationDispatchSummaryResponse>>> {
        val result = queries.findPage(AdminNotificationDispatchPageQuery(AdminNotificationPageQuery(page, size), dispatchStatus(status)))
        return ResponseEntity.ok(
            CommonResponse.success(
                AdminNotificationPageResponse(
                    result.content.map { it.response() },
                    result.page,
                    result.size,
                    result.totalElements,
                    result.totalElements / result.size + if (result.totalElements % result.size == 0L) 0 else 1,
                ),
            ),
        )
    }

    /**
     * 발송 상세 경로를 binding한다.
     * @param dispatchId 조회할 발송 ID
     * @return HTTP 200, 저장된 상세
     */
    @GetMapping("/{dispatchId}")
    fun find(
        @PathVariable dispatchId: Long,
    ): ResponseEntity<CommonResponse<AdminNotificationDispatchResponse>> =
        ResponseEntity.ok(CommonResponse.success(queries.find(dispatchId).response()))

    /**
     * 확정 명단의 처리 상태를 cursor로 읽는다.
     * @param dispatchId 조회할 발송 ID
     * @param afterAccountId 직전 페이지 마지막 계정. 생략하면 첫 페이지
     * @param status 선택 처리 상태 이름
     * @param size 기본 50인 응답 크기
     * @return HTTP 200, 안전한 처리 필드와 다음 cursor
     * @throws MateException 알 수 없는 상태 이름은 C001
     */
    @GetMapping("/{dispatchId}/recipients")
    fun recipients(
        @PathVariable dispatchId: Long,
        @RequestParam(required = false) afterAccountId: Long?,
        @RequestParam(required = false) status: String?,
        @RequestParam(defaultValue = "50") size: Int,
    ): ResponseEntity<CommonResponse<AdminNotificationRecipientPageResponse>> {
        val result = queries.recipients(AdminNotificationRecipientPageQuery(dispatchId, afterAccountId, recipientStatus(status), size))
        return ResponseEntity.ok(
            CommonResponse.success(
                AdminNotificationRecipientPageResponse(
                    result.content.map {
                        AdminNotificationRecipientResponse(
                            it.accountId,
                            it.status,
                            it.attemptCount,
                            it.totalAttemptCount,
                            it.failureCode,
                        )
                    },
                    result.nextAfterAccountId,
                ),
            ),
        )
    }

    /** 필터 부재는 null로 유지하고 알 수 없는 이름은 원문을 노출하지 않는 binding 오류로 거부한다. */
    private fun dispatchStatus(value: String?): AdminNotificationDispatchStatus? =
        value?.let { raw ->
            AdminNotificationDispatchStatus.entries.firstOrNull { it.name == raw }
                ?: throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }

    /** 필터 부재와 알 수 없는 상태를 구분한다. 원문을 예외 메시지에 넣지 않는다. */
    private fun recipientStatus(value: String?): AdminNotificationRecipientStatus? =
        value?.let { raw ->
            AdminNotificationRecipientStatus.entries.firstOrNull { it.name == raw }
                ?: throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
}
