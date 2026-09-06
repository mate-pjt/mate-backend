package kr.co.mate.mate_api.adapter.input.web.biddeadlinereminder

import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderActor
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRuleResult
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderRuleUseCase
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.CreateBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.DeleteBidDeadlineReminderRuleCommand
import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.UpdateBidDeadlineReminderRuleCommand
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

/** 기존 INTERNAL_API 보안 아래 JSON과 인증 주체를 규칙 use case로 전달한다. 업무 오류의 HTTP 변환은 전역 처리기가 맡는다. */
@RestController
@RequestMapping("/api/v1/admin/bid-notice-deadline-reminder-rules")
class BidDeadlineReminderRuleController(
    private val rules: BidDeadlineReminderRuleUseCase,
    private val actors: AdminRequestActorResolver,
) {
    /**
     * 활성 공통 규칙을 조회한다.
     * @return HTTP 200과 CommonResponse로 감싼 목록. 활성 규칙이 없으면 빈 배열
     */
    @GetMapping
    fun list(): ResponseEntity<CommonResponse<List<BidDeadlineReminderRuleResponse>>> =
        ResponseEntity.ok(CommonResponse.success(rules.list().map { it.toResponse() }))

    /**
     * JSON 간격을 받아 새 규칙 생성을 요청한다.
     * @param request 필수 표시값과 DAY/HOUR/MINUTE 단위
     * @param authentication 내부 API 보안이 확인한 인증 정보
     * @return HTTP 201과 생성된 규칙 응답
     */
    @PostMapping
    fun create(
        @RequestBody request: CreateBidDeadlineReminderRuleRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<BidDeadlineReminderRuleResponse>> =
        ResponseEntity.status(HttpStatus.CREATED).body(
            CommonResponse.success(
                rules.create(CreateBidDeadlineReminderRuleCommand(request.value, request.unit, actor(authentication))).toResponse(),
            ),
        )

    /**
     * 경로의 규칙을 요청 본문의 기대 버전으로 수정한다.
     * @param ruleId 수정할 규칙의 경로 식별자
     * @param request 새 간격과 마지막으로 조회한 expectedRevision
     * @param authentication 내부 API 보안이 확인한 인증 정보
     * @return HTTP 200과 저장된 규칙 응답
     */
    @PutMapping("/{ruleId}")
    fun update(
        @PathVariable ruleId: Long,
        @RequestBody request: UpdateBidDeadlineReminderRuleRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<BidDeadlineReminderRuleResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                rules
                    .update(
                        UpdateBidDeadlineReminderRuleCommand(
                            ruleId,
                            request.value,
                            request.unit,
                            request.expectedRevision,
                            actor(authentication),
                        ),
                    ).toResponse(),
            ),
        )

    /**
     * query의 기대 버전으로 규칙 삭제를 요청한다.
     * @param ruleId 삭제할 규칙의 경로 식별자
     * @param expectedRevision 마지막으로 조회한 버전. query에서 생략할 수 없다.
     * @param authentication 내부 API 보안이 확인한 인증 정보
     * @return HTTP 200과 data 없는 CommonResponse 성공 응답
     * @throws MateException 필수 expectedRevision query가 없으면 공통 입력 오류(C001)
     */
    @DeleteMapping("/{ruleId}")
    fun delete(
        @PathVariable ruleId: Long,
        @RequestParam(required = false) expectedRevision: Long?,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<Unit>> {
        // 필수 query 누락도 이 요청 경계에서 기존 공통 입력 오류로 돌려준다.
        val revision = expectedRevision ?: throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        rules.delete(DeleteBidDeadlineReminderRuleCommand(ruleId, revision, actor(authentication)))
        return ResponseEntity.ok(CommonResponse.success())
    }

    /** 내부 인증의 실제 principal과 선택적 관리자 ID만 전달하고 계정 정보를 추정하지 않는다. */
    private fun actor(authentication: Authentication): BidDeadlineReminderActor =
        actors.resolve(authentication).let { BidDeadlineReminderActor(it.principal, it.operatorId) }

    private fun BidDeadlineReminderRuleResult.toResponse() =
        BidDeadlineReminderRuleResponse(id, value, unit, offsetMinutes, effectiveFrom, revision, createdAt, updatedAt)
}
