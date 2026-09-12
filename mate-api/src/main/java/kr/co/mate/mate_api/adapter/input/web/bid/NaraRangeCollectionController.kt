package kr.co.mate.mate_api.adapter.input.web.bid

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraRangeCreateRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraRangePreviewRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraRangePageResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraRangePreviewResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraRangeRequestDetailResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraRangeRequestResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionPreviewUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageQuery
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 기존 관리자 인증을 사용하여 HTTP 바인딩·상태·응답 변환만 수행한다. 새 관리자 신원을 만들지 않는다. */
@RestController
@RequestMapping("/api/v1/admin/nara")
class NaraRangeCollectionController(
    private val previewUseCase: NaraRangeCollectionPreviewUseCase,
    private val createUseCase: NaraRangeCollectionCreateUseCase,
    private val queryUseCase: NaraRangeCollectionQueryUseCase,
    private val actorResolver: AdminRequestActorResolver,
) {
    /**
     * 목록 미리보기를 HTTP 200으로 노출한다.
     * @param request 기간·그룹·모드·페이지 크기다.
     * @return 공통 봉투의 실행 전 확인 계획이다.
     */
    @PostMapping("/range-collection-previews")
    fun preview(
        @Valid @RequestBody request: NaraRangePreviewRequest,
    ): ResponseEntity<CommonResponse<NaraRangePreviewResponse>> =
        ResponseEntity.ok(CommonResponse.success(previewUseCase.preview(request.toCommand()).toResponse()))

    /**
     * 같은 요청의 복원도 실제 request ID를 가진 HTTP 202로 반환한다.
     * @param request 확인된 계획과 UUID 요청 키다.
     * @param authentication 기존 보안 체인이 제공한 인증 주체다.
     * @return 실행 완료가 아닌 접수 결과다. NO_ACTION도 data가 null이 아니다.
     */
    @PostMapping("/range-collection-requests")
    fun create(
        @Valid @RequestBody request: NaraRangeCreateRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<NaraRangeRequestResponse>> =
        ResponseEntity.accepted().body(
            CommonResponse.success(createUseCase.create(request.toCommand(actorResolver.resolve(authentication).principal)).toResponse()),
        )

    /**
     * 최근 접수 시각·ID 내림차순의 요청 목록을 노출한다.
     * @param page 0부터 시작하는 페이지 번호다.
     * @param size 페이지당 항목 수이며 최대100이다.
     * @return 각 접수의 당시 선택·요약과 전체 페이지 수다.
     */
    @GetMapping("/range-collection-requests")
    fun list(
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<NaraRangePageResponse<NaraRangeRequestResponse>>> =
        ResponseEntity.ok(CommonResponse.success(queryUseCase.list(NaraRangePageQuery(page, size)).toResponse()))

    /**
     * 요청 상세의 실제 target과 접수 구간을 별도 페이지로 노출한다.
     * @param requestId 응답에서 받은 10진 문자열 요청 ID다.
     * @param targetPage target의 0기준 페이지다.
     * @param targetSize target 페이지 크기(최대100)다.
     * @param intervalPage 접수 구간의 0기준 페이지다.
     * @param intervalSize 구간 페이지 크기(최대100)다.
     * @return 당시 계획과 실제 target 상세다.
     */
    @GetMapping("/range-collection-requests/{requestId}")
    fun find(
        @PathVariable requestId: Long,
        @RequestParam(defaultValue = "0") targetPage: Int,
        @RequestParam(defaultValue = "20") targetSize: Int,
        @RequestParam(defaultValue = "0") intervalPage: Int,
        @RequestParam(defaultValue = "20") intervalSize: Int,
    ): ResponseEntity<CommonResponse<NaraRangeRequestDetailResponse>> =
        ResponseEntity.ok(
            CommonResponse.success(
                queryUseCase
                    .find(
                        NaraRangeDetailQuery(
                            requestId,
                            NaraRangePageQuery(targetPage, targetSize),
                            NaraRangePageQuery(intervalPage, intervalSize),
                        ),
                    ).toResponse(),
            ),
        )

    /**
     * 응답을 잃은 접수를 primary DB의 커밋 결과로 복원한다.
     * @param requestKey 최초 전송 때 보존한 UUID다.
     * @return 실제 저장된 접수 요약이다. 404는 전송 실패 확정으로 해석하지 않는다.
     */
    @GetMapping("/range-collection-requests/by-key/{requestKey}")
    fun findByKey(
        @PathVariable requestKey: String,
    ): ResponseEntity<CommonResponse<NaraRangeRequestResponse>> =
        ResponseEntity.ok(CommonResponse.success(queryUseCase.findByKey(requestKey).toResponse()))
}
