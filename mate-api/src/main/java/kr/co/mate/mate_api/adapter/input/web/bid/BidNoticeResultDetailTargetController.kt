package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraRangeOwnedWriteRequest
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeResultDetailTargetSnapshotResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeResultUnresolvedTargetsResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultDetailTargetSnapshotUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultUnresolvedTargetQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** BID_RESULT DETAIL snapshot 확정과 immutable unresolved target 조회 HTTP 경계다. */
@RestController
@RequestMapping("/internal/v1/nara/collection-runs/{collectionRunId}/operations/BID_RESULT")
class BidNoticeResultDetailTargetController(
    private val snapshotUseCase: BidNoticeResultDetailTargetSnapshotUseCase,
    private val queryUseCase: BidNoticeResultUnresolvedTargetQueryUseCase,
) {
    @PostMapping("/detail-targets", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun create(
        @PathVariable collectionRunId: Long,
        @RequestBody(required = false) request: NaraRangeOwnedWriteRequest? = null,
    ): ResponseEntity<CommonResponse<BidNoticeResultDetailTargetSnapshotResponse>> {
        val result = snapshotUseCase.create(collectionRunId, request?.rangeOwnership?.toOwnership(collectionRunId))
        return ResponseEntity
            .status(if (result.duplicate) HttpStatus.OK else HttpStatus.CREATED)
            .body(CommonResponse.success(result.toResponse()))
    }

    @GetMapping("/unresolved-targets", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun find(
        @PathVariable collectionRunId: Long,
        @RequestParam(required = false) afterTargetId: Long?,
        @RequestParam(defaultValue = "1000") limit: Int,
    ): CommonResponse<BidNoticeResultUnresolvedTargetsResponse> =
        CommonResponse.success(queryUseCase.find(collectionRunId, afterTargetId, limit).toResponse())
}
