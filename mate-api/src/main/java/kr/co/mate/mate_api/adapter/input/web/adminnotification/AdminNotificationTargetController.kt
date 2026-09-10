package kr.co.mate.mate_api.adapter.input.web.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationSearchQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTargetUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.PreviewAdminNotificationQuery
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplateReference
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 관리자 검색·미리보기 HTTP 모델을 application 입력으로 바꾼다. 명단 저장이나 SQL을 수행하지 않는다. */
@RestController
@RequestMapping("/api/v1/admin")
class AdminNotificationTargetController(
    private val targets: AdminNotificationTargetUseCase,
) {
    /**
     * 회사 선택 검색을 binding한다.
     * @param query 필수 검색어
     * @param page 0부터 시작하는 page
     * @param size 기본 20의 page 크기
     * @return HTTP 200, 회사 최소 필드 page
     * @throws MateException query 누락이면 C001
     */
    @GetMapping("/notification-targets/companies")
    fun companies(
        @RequestParam(required = false) query: String?,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<AdminNotificationPageResponse<AdminNotificationCompanyResponse>>> {
        val result = targets.searchCompanies(search(query, page, size))
        return ResponseEntity.ok(
            CommonResponse.success(
                AdminNotificationPageResponse(
                    result.content.map {
                        AdminNotificationCompanyResponse(
                            it.companyId,
                            it.companyName,
                            it.businessNumber,
                            it.verificationStatus,
                        )
                    },
                    result.page,
                    result.size,
                    result.totalElements,
                    pages(result.totalElements, result.size),
                ),
            ),
        )
    }

    /**
     * 계정 선택 검색을 binding한다.
     * @param query 필수 검색어
     * @param page 0부터 시작하는 page
     * @param size 기본 20의 page 크기
     * @return HTTP 200, 계정 최소 필드 page
     * @throws MateException query 누락이면 C001
     */
    @GetMapping("/notification-targets/accounts")
    fun accounts(
        @RequestParam(required = false) query: String?,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<AdminNotificationPageResponse<AdminNotificationAccountResponse>>> {
        val result = targets.searchAccounts(search(query, page, size))
        return ResponseEntity.ok(
            CommonResponse.success(
                AdminNotificationPageResponse(
                    result.content.map { AdminNotificationAccountResponse(it.accountId, it.name, it.email) },
                    result.page,
                    result.size,
                    result.totalElements,
                    pages(result.totalElements, result.size),
                ),
            ),
        )
    }

    /**
     * 미리보기 JSON을 검증된 application 입력으로 변환한다.
     * @param request 필수 대상·최종 내용과 선택 출처
     * @return HTTP 200, 표시 내용과 예상 인원/조회 시작시각
     */
    @PostMapping("/notification-previews")
    fun preview(
        @RequestBody request: PreviewAdminNotificationRequest,
    ): ResponseEntity<CommonResponse<AdminNotificationPreviewResponse>> {
        val result =
            targets.preview(
                PreviewAdminNotificationQuery(
                    AdminNotificationTarget(request.target.type, request.target.companyId, request.target.accountId),
                    AdminNotificationContent(request.content.title, request.content.body, request.content.actionPath),
                    reference(request.templateReference),
                ),
            )
        return ResponseEntity.ok(
            CommonResponse.success(
                AdminNotificationPreviewResponse(
                    AdminNotificationTargetResponse(result.target.type, result.target.companyId, result.target.accountId),
                    result.targetSummary,
                    result.title,
                    result.body,
                    result.actionPath,
                    result.estimatedCount,
                    result.checkedAt,
                    result.sourceTemplateId,
                    result.sourceTemplateName,
                    result.sourceTemplateRevision,
                ),
            ),
        )
    }

    /** 두 출처 필드가 모두 없으면 직접 작성, 하나만 있으면 유효한 application 입력을 만들 수 없다. */
    private fun reference(request: AdminNotificationTemplateReferenceRequest?): AdminNotificationTemplateReference? {
        if (request == null || (request.templateId == null && request.expectedRevision == null)) return null
        return AdminNotificationTemplateReference(
            request.templateId ?: throw MateException(AdminNotificationErrorCode.INVALID_INPUT),
            request.expectedRevision ?: throw MateException(AdminNotificationErrorCode.INVALID_INPUT),
        )
    }

    /** 필수 query의 null은 C001로 바꾸고, 존재하는 값의 범위는 application 입력이 검사한다. */
    private fun search(
        value: String?,
        page: Int,
        size: Int,
    ) = AdminNotificationSearchQuery(
        value ?: throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE),
        AdminNotificationPageQuery(page, size),
    )

    /** 전체 건수의 올림 나눗셈에서 덧셈 overflow를 피한다. */
    private fun pages(
        total: Long,
        size: Int,
    ): Long = total / size + if (total % size == 0L) 0 else 1
}
