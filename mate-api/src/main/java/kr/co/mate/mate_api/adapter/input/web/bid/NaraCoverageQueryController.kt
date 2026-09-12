package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraCoverageDayResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraCoverageRangeResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQuery
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQueryUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

/** 기존 관리자 보안 경로 안에서 날짜·업무 바인딩과 HTTP DTO 변환만 담당한다. */
@RestController
@RequestMapping("/api/v1/admin/nara/collection-coverage")
class NaraCoverageQueryController(
    private val useCase: NaraCoverageQueryUseCase,
) {
    /**
     * 서울 날짜 범위를 날짜별 요약 응답으로 노출한다.
     * @param startDate 포함할 시작 날짜(ISO yyyy-MM-dd)
     * @param endDate 포함할 마지막 날짜(ISO yyyy-MM-dd)
     * @param businessType 선택 업무. 생략하면 지원 업무 전체다.
     * @return 공통 성공 봉투의 날짜별 요약이다.
     */
    @GetMapping
    fun getRange(
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) startDate: LocalDate,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) endDate: LocalDate,
        @RequestParam(required = false) businessType: BidType?,
    ): ResponseEntity<CommonResponse<NaraCoverageRangeResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getRange(NaraCoverageQuery(startDate, endDate, businessType)).toResponse()))

    /**
     * 하루의 칸과 직접 조회 가능한 안전한 인증 목록을 노출한다.
     * @param date 조회할 서울 날짜(ISO yyyy-MM-dd)
     * @param businessType 선택 업무. 생략하면 지원 업무 전체다.
     * @return 공통 성공 봉투의 48칸 상세 응답이다.
     */
    @GetMapping("/days/{date}")
    fun getDay(
        @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate,
        @RequestParam(required = false) businessType: BidType?,
    ): ResponseEntity<CommonResponse<NaraCoverageDayResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getDay(NaraCoverageQuery(date, date, businessType)).toResponse()))
}
