package kr.co.mate.mate_api.domain.bid.collectioncoverage

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.Instant

/** 원문을 재파싱하지 않고 비교할 페이지 메타데이터다. 원문 내용은 이 모델에 넣지 않는다. */
data class NaraCollectionCoveragePageMetadata(
    val group: NaraCollectionCoverageGroup,
    val requestPage: Int,
    val requestPageSize: Int?,
    val windowStart: Instant?,
    val windowEndExclusive: Instant?,
    val responsePage: Int?,
    val responsePageSize: Int?,
    val totalCount: Long?,
    val rowIdentities: List<String>,
    val payloadFingerprint: String,
    val invalidReason: NaraCollectionCoverageReason?,
    val responseKind: NaraCollectionCoverageResponseKind = NaraCollectionCoverageResponseKind.PAGE,
)

/** EXPLICIT_NO_DATA는 응답 page/size가 실제 제공되었다는 뜻이 아니라 원천 resultCode 03의 명시적 0건 선언이다. */
enum class NaraCollectionCoverageResponseKind { PAGE, EXPLICIT_NO_DATA }

/** 동일 실행의 저장 원문과 현재 정규화 Job을 연결한 읽기 증거다. metadata가 없으면 인증할 수 없다. */
data class NaraCollectionCoveragePageEvidence(
    val jobId: Long,
    val payloadId: Long?,
    val group: NaraCollectionCoverageGroup,
    val pageNo: Int,
    val metadata: NaraCollectionCoveragePageMetadata?,
    val jobStatus: NaraSourcePayloadJobStatus,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
)

/** 페이지 수신 증거와 정상 저장 결과는 서로 독립적으로 판정한다. */
enum class NaraCollectionCoverageCheck { UNKNOWN, PENDING, COMPLETE, INVALID }

/** INVALID는 동일 원문으로 회복되지 않는 결과이며 호출자는 실행 실패를 보고하고 새 실행으로 재수집한다. */
enum class NaraCollectionCoverageStatus { LEGACY_UNVERIFIED, PENDING, VERIFIED, INVALID }

/** 외부에 노출 가능한 제한된 실패 이유이며 원문 값이나 상세 파싱 오류를 포함하지 않는다. */
enum class NaraCollectionCoverageReason {
    MISSING_GROUP,
    MISSING_PAGE,
    PROCESSING,
    MALFORMED_METADATA,
    SOURCE_ERROR,
    REQUEST_MISMATCH,
    RESPONSE_MISMATCH,
    TOTAL_COUNT_CHANGED,
    PAGE_LIMIT_EXCEEDED,
    ROW_COUNT_MISMATCH,
    DUPLICATE_IDENTITY,
    UNEXPECTED_GROUP,
    MISSING_METADATA,
    NORMALIZATION_FAILED,
    JOB_MISMATCH,
}

/** 하나의 업무·조회 기준에 대한 검증 결과다. expectedPageCount/totalCount의 null은 아직 응답 근거가 없음을 뜻한다. */
data class NaraCollectionCoverageGroupAssessment(
    val group: NaraCollectionCoverageGroup,
    val queryProof: NaraCollectionCoverageCheck,
    val normalization: NaraCollectionCoverageCheck,
    val reason: NaraCollectionCoverageReason?,
    val expectedPageCount: Int?,
    val receivedPageCount: Int,
    val totalCount: Long?,
)

/** 모든 예상 group의 실제 근거를 합친 판정이며 legacy에는 예상 계획이 없으므로 groups가 비어 있다. */
data class NaraCollectionCoverageAssessment(
    val status: NaraCollectionCoverageStatus,
    val queryProof: NaraCollectionCoverageCheck,
    val normalization: NaraCollectionCoverageCheck,
    val groups: List<NaraCollectionCoverageGroupAssessment>,
    val reason: NaraCollectionCoverageReason? = null,
)
