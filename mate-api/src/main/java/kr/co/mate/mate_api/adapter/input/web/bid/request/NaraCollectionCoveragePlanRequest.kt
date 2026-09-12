package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageGroupCommand
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import java.time.OffsetDateTime

/** 신규 클라이언트가 명시적으로 전달하는 V1 페이지 증거 계획이다. 종료 시각은 포함하지 않는다. */
data class NaraCollectionCoveragePlanRequest(
    val version: Int,
    val windowStart: OffsetDateTime,
    val windowEndExclusive: OffsetDateTime,
    val pageSize: Int,
    @field:Valid @field:Size(min = 1, max = 6)
    val expectedGroups: List<NaraCollectionCoverageGroupRequest>,
)

/** 공사·물품·용역의 정확한 sourceOperation과 REGISTERED_AT/CHANGED_AT을 전달한다. */
data class NaraCollectionCoverageGroupRequest(
    val sourceOperation: NaraSourceOperation,
    val queryType: NaraBidNoticeQueryType,
)

/**
 * HTTP 계획을 application 입력으로 변환한다.
 * @receiver 새 실행에 부착할 optional 완료 증거 계획이다.
 * @return HTTP 타입을 포함하지 않는 계획 command다.
 */
fun NaraCollectionCoveragePlanRequest.toCommand(): NaraCollectionCoveragePlanCommand =
    NaraCollectionCoveragePlanCommand(
        version,
        windowStart,
        windowEndExclusive,
        pageSize,
        expectedGroups.map { NaraCollectionCoverageGroupCommand(it.sourceOperation, it.queryType) },
    )
