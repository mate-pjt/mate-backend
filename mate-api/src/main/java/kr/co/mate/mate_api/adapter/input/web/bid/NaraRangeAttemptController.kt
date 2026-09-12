package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraRangeAttemptClaimRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraRangeAttemptTerminalRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraRangeLeaseRenewalRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.rangePositiveLong
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraRangeAttemptClaimResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraRangeAttemptProgressResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraRangeAttemptTerminalResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraRangeLeaseRenewalResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 기존 internal 인증 아래 실제 준비 시도의 claim·갱신·조회만 제공하며 준비나 외부 dispatch는 노출하지 않는다. */
@RestController
@RequestMapping("/internal/v1/nara/range-collection/attempts", produces = [MediaType.APPLICATION_JSON_VALUE])
class NaraRangeAttemptController(
    private val claimUseCase: NaraRangeAttemptClaimUseCase,
    private val renewalUseCase: NaraRangeLeaseRenewalUseCase,
    private val progressUseCase: NaraRangeAttemptProgressUseCase,
    private val terminalUseCase: NaraRangeAttemptTerminalUseCase,
) {
    /**
     * 원래 처리권의 최종 보고를 한 번 확정하거나 같은 영수증을 복원한다.
     * @param attemptId 실제 시도의 양수 십진 문자열이다.
     * @param request 최대 6개 그룹의 명시 최종 보고이며 서버 소유 범위는 포함하지 않는다.
     * @return 최초/재전송 모두 cache하지 않는 200 영수증이다. 검토 필요 종료는 성공이 아니다.
     */
    @PostMapping("/{attemptId}/terminal", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun terminal(
        @PathVariable attemptId: String,
        @RequestBody request: NaraRangeAttemptTerminalRequest,
    ): ResponseEntity<CommonResponse<NaraRangeAttemptTerminalResponse>> =
        success(terminalUseCase.terminate(request.toCommand(attemptId)).toResponse())

    /**
     * 내부 worker의 최초 claim 또는 같은 key 복원을 200 응답으로 전달한다.
     * @param attemptId path의 양수 Long 십진 문자열이다.
     * @param request 원래 요청·대상·논리 worker identity이며 원천 범위는 없다.
     * @return cache하지 않는 실제 연결 결과다. 최초 claim 시각과 현재 lease는 별도 필드다.
     */
    @PostMapping("/{attemptId}/claim", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun claim(
        @PathVariable attemptId: String,
        @RequestBody request: NaraRangeAttemptClaimRequest,
    ): ResponseEntity<CommonResponse<NaraRangeAttemptClaimResponse>> =
        success(claimUseCase.claim(request.toCommand(attemptId)).toResponse())

    /**
     * 명시한 순서/key의 갱신 결과를 그대로 반환한다.
     * @param attemptId path의 실제 시도 ID 문자열이다.
     * @param request 고정 처리권과 마지막 또는 다음 갱신 identity다.
     * @return 수락 원값과 현재 상태를 분리한 200 응답이다.
     */
    @PostMapping("/{attemptId}/lease-renewals", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun renew(
        @PathVariable attemptId: String,
        @RequestBody request: NaraRangeLeaseRenewalRequest,
    ): ResponseEntity<CommonResponse<NaraRangeLeaseRenewalResponse>> =
        success(renewalUseCase.renew(request.toCommand(attemptId)).toResponse())

    /**
     * 연결된 실제 접수 현황만 읽어 상태 변경 없이 전달한다.
     * @param attemptId path의 실제 시도 ID 문자열이다.
     * @param requestId consumer가 이미 아는 원래 요청 ID 문자열이다. 누락도 명시 NRC001/400으로 거절한다.
     * @param targetId 원래 실행 대상 ID 문자열이다. 누락도 명시 NRC001/400으로 거절한다.
     * @return PREPARED도 명시 null을 가진 200이며 현재 유효성은 쓰기 허가가 아니다.
     */
    @GetMapping("/{attemptId}/progress")
    fun progress(
        @PathVariable attemptId: String,
        @RequestParam(required = false) requestId: String?,
        @RequestParam(required = false) targetId: String?,
    ): ResponseEntity<CommonResponse<NaraRangeAttemptProgressResponse>> =
        success(
            progressUseCase
                .getProgress(
                    NaraRangeAttemptProgressQuery(
                        rangePositiveLong(requestId),
                        rangePositiveLong(targetId),
                        rangePositiveLong(attemptId),
                    ),
                ).toResponse(),
        )

    /** 현재 상태 응답을 cache하지 않아 재사용한 응답이 새 처리권처럼 보이지 않게 한다. */
    private fun <T> success(value: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(value))
}
