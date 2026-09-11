package kr.co.mate.mate_api.adapter.input.web.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTemplateResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTemplateUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.CreateAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.DisableAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.UpdateAdminNotificationTemplateCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplate
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 기존 INTERNAL_API 아래 템플릿 HTTP binding과 성공 응답을 제공한다. 캐시 정책은 feature filter가 소유한다. */
@RestController
@RequestMapping("/api/v1/admin/notification-templates")
class AdminNotificationTemplateController(
    private val templates: AdminNotificationTemplateUseCase,
    private val actors: AdminRequestActorResolver,
) {
    /**
     * 원본 목록 요청을 binding한다.
     * @param activeOnly true/false 문자열이며 기본 true
     * @param page 0부터 시작하는 page
     * @param size 기본 20인 page 크기
     * @return HTTP 200, CommonResponse의 원본 page
     */
    @GetMapping
    fun list(
        @RequestParam(defaultValue = "true") activeOnly: String,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<AdminNotificationPageResponse<AdminNotificationTemplateResponse>>> {
        val active = activeOnly.toBooleanStrictOrNull() ?: throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        val result = templates.list(AdminNotificationPageQuery(page, size), active)
        return ResponseEntity.ok(
            CommonResponse.success(
                AdminNotificationPageResponse(
                    result.content.map { it.response() },
                    result.page,
                    result.size,
                    result.totalElements,
                    pages(result.totalElements, result.size),
                ),
            ),
        )
    }

    /**
     * 원본 단건을 binding한다.
     * @param templateId 경로의 원본 ID
     * @return HTTP 200, 원본의 현재 HTTP 표현
     */
    @GetMapping("/{templateId}")
    fun find(
        @PathVariable templateId: Long,
    ): ResponseEntity<CommonResponse<AdminNotificationTemplateResponse>> =
        ResponseEntity.ok(CommonResponse.success(templates.find(templateId).response()))

    /**
     * 원본 생성 JSON과 신뢰한 인증값을 application에 전달한다.
     * @param request 이름과 문구 JSON
     * @param authentication 기존 보안이 확인한 인증 주체
     * @return HTTP 201, 생성 원본
     */
    @PostMapping
    fun create(
        @RequestBody request: CreateAdminNotificationTemplateRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminNotificationTemplateResponse>> =
        ResponseEntity.status(HttpStatus.CREATED).body(
            CommonResponse.success(
                templates
                    .create(
                        CreateAdminNotificationTemplateCommand(
                            AdminNotificationTemplate(
                                request.name,
                                AdminNotificationContent(request.title, request.body, request.actionPath),
                            ),
                            actor(authentication),
                        ),
                    ).response(),
            ),
        )

    /**
     * 원본 수정 JSON을 application에 전달한다.
     * @param templateId 경로 ID
     * @param request 새 필드와 필수 기대 버전
     * @param authentication 기존 보안이 확인한 주체
     * @return HTTP 200, 수정 결과
     */
    @PutMapping("/{templateId}")
    fun update(
        @PathVariable templateId: Long,
        @RequestBody request: UpdateAdminNotificationTemplateRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminNotificationTemplateResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                templates
                    .update(
                        UpdateAdminNotificationTemplateCommand(
                            templateId,
                            request.expectedRevision,
                            AdminNotificationTemplate(
                                request.name,
                                AdminNotificationContent(request.title, request.body, request.actionPath),
                            ),
                            actor(authentication),
                        ),
                    ).response(),
            ),
        )

    /**
     * 비활성화 요청의 필수 query를 binding한다.
     * @param templateId 경로 ID
     * @param expectedRevision 필수 query 버전
     * @param authentication 기존 보안이 확인한 주체
     * @return HTTP 200, data 없는 성공 응답
     * @throws MateException 버전 query 누락이면 C001 binding 오류
     */
    @DeleteMapping("/{templateId}")
    fun disable(
        @PathVariable templateId: Long,
        @RequestParam(required = false) expectedRevision: Long?,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<Unit>> {
        templates.disable(
            DisableAdminNotificationTemplateCommand(
                templateId,
                expectedRevision ?: throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE),
                actor(authentication),
            ),
        )
        return ResponseEntity.ok(CommonResponse.success())
    }

    /** 요청 본문의 주체를 사용하지 않고 기존 resolver가 확인한 값만 업무 입력으로 옮긴다. */
    private fun actor(authentication: Authentication): AdminNotificationActor =
        actors.resolve(authentication).let { AdminNotificationActor(it.principal, it.operatorId) }

    private fun AdminNotificationTemplateResult.response() =
        AdminNotificationTemplateResponse(
            templateId,
            name,
            title,
            body,
            actionPath,
            revision,
            disabledAt,
            createdPrincipal,
            createdOperatorId,
            updatedPrincipal,
            updatedOperatorId,
            createdAt,
            updatedAt,
        )

    /** 전체 건수의 올림 나눗셈을 덧셈 overflow 없이 계산한다. */
    private fun pages(
        total: Long,
        size: Int,
    ): Long = total / size + if (total % size == 0L) 0 else 1
}
