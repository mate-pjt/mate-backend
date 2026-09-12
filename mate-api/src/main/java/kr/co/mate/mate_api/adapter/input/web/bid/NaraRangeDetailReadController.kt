package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.rangePositiveLong
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraRangeNoticesResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailReadUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNoticesQuery
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 기존 internal 인증 아래 완료 목록의 실제 대상 읽기만 노출한다. */
@RestController
@RequestMapping("/internal/v1/nara/range-collection/attempts", produces = [MediaType.APPLICATION_JSON_VALUE])
class NaraRangeDetailReadController(
    private val useCase: NaraRangeDetailReadUseCase,
) {
    /**
     * 읽기 입력의 십진 문자열 형식을 검산해 cache 없는 실제 페이지를 반환한다.
     * @param attemptId 서버 발급 시도 ID다.
     * @param requestId 원래 요청 ID이며 누락은 잘못된 입력이다.
     * @param targetId 원래 대상 ID이며 누락은 잘못된 입력이다.
     * @param afterBidNoticeId 직전 페이지의 마지막 공고 ID이며 생략하면 첫 페이지다.
     * @param limit 1~1000의 조회 크기이며 생략하면 1000이다.
     * @return 내부 인증 아래 200 결과이며 마지막 cursor는 null이다.
     */
    @GetMapping("/{attemptId}/notices")
    fun notices(
        @PathVariable attemptId: String,
        @RequestParam(required = false) requestId: String?,
        @RequestParam(required = false) targetId: String?,
        @RequestParam(required = false) afterBidNoticeId: String?,
        @RequestParam(defaultValue = "1000") limit: String,
    ): ResponseEntity<CommonResponse<NaraRangeNoticesResponse>> {
        val size = rangePositiveLong(limit)
        if (size > 1000) throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        val result =
            useCase.notices(
                NaraRangeNoticesQuery(
                    rangePositiveLong(requestId),
                    rangePositiveLong(targetId),
                    rangePositiveLong(attemptId),
                    afterBidNoticeId?.let { rangePositiveLong(it) },
                    size.toInt(),
                ),
            )
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(result.toResponse()))
    }
}
