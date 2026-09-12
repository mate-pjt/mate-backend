package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageResult
import java.time.OffsetDateTime

/** 실제 수락된 불변 계획의 echo이며 legacy 생성 응답에서는 null이다. */
data class NaraCollectionCoveragePlanResponse(
    val version: Int,
    val windowStart: OffsetDateTime,
    val windowEndExclusive: OffsetDateTime,
    val pageSize: Int,
    val expectedGroups: List<NaraCollectionCoveragePlannedGroupResponse>,
)

/** 수락된 계획의 업무·조회 기준 조합이다. */
data class NaraCollectionCoveragePlannedGroupResponse(
    val sourceOperation: String,
    val queryType: String,
)

/**
 * 저장 계획을 외부 클라이언트가 검산할 응답으로 바꾼다.
 * @receiver DB에서 읽어 확인한 수락 계획이다.
 * @return 생성 요청과 같은 필드명을 사용하는 UTC 계획 표현이다.
 */
fun NaraCollectionCoveragePlanResult.toResponse(): NaraCollectionCoveragePlanResponse =
    NaraCollectionCoveragePlanResponse(
        version,
        windowStart,
        windowEndExclusive,
        pageSize,
        expectedGroups.map {
            NaraCollectionCoveragePlannedGroupResponse(it.sourceOperation.name, it.queryType.name)
        },
    )

/** 목록 페이지 증거의 확인 상태다. INVALID이면 동일 run polling을 중단하고 실패 보고 후 새 run을 사용한다. */
data class NaraCollectionCoverageResponse(
    val status: String,
    val queryProof: String,
    val normalization: String,
    val reason: String?,
    val checkedAt: OffsetDateTime,
    val verifiedAt: OffsetDateTime?,
    val groups: List<NaraCollectionCoverageGroupResponse>,
)

/** 원문과 공고 식별자 없이 그룹별 건수·완료 판단만 제공한다. */
data class NaraCollectionCoverageGroupResponse(
    val sourceOperation: String,
    val queryType: String,
    val queryProof: String,
    val normalization: String,
    val reason: String?,
    val expectedPageCount: Int?,
    val receivedPageCount: Int,
    val totalCount: Long?,
)

/**
 * 검증 결과를 optional HTTP coverage 필드로 변환한다.
 * @receiver application이 확인한 목록 페이지 증거 결과다.
 * @return 원문을 포함하지 않는 안정된 문자열 상태·사유 응답이다.
 */
fun NaraCollectionCoverageResult.toResponse(): NaraCollectionCoverageResponse =
    NaraCollectionCoverageResponse(
        status.name,
        queryProof.name,
        normalization.name,
        reason?.name,
        checkedAt,
        verifiedAt,
        groups.map {
            NaraCollectionCoverageGroupResponse(
                it.sourceOperation.name,
                it.queryType.name,
                it.queryProof.name,
                it.normalization.name,
                it.reason?.name,
                it.expectedPageCount,
                it.receivedPageCount,
                it.totalCount,
            )
        },
    )
