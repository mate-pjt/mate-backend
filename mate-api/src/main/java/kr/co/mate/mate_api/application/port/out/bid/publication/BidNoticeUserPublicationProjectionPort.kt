package kr.co.mate.mate_api.application.port.out.bid.publication

import java.time.OffsetDateTime

/**
 * 검증된 하위 수집의 최초 시도를 공고의 사용자 공개 여부에 반영한다.
 *
 * 전달받은 결과는 작업 전체의 실패에서 추측한 값이 아니라 원문 처리와 공고별 수집 결과에서 직접 확인한 사실이어야 한다.
 * 같은 요구사항을 다시 전달하거나 더 늦은 수집 사실을 전달해도 최초 시도와 이미 만들어진 공개 시각은 바뀌지 않는다.
 * 마지막 최초 시도 시각은 수집 근거로 보존하며, 사용자 공개 기록을 처음 작성한 시각과 구별한다.
 * 지연 반영된 시도 때문에 새 공개 기록 작성 시각을 과거로 소급하지 않는다.
 */
fun interface BidNoticeUserPublicationProjectionPort {
    /**
     * 하나 이상의 공고에 속한 검증된 최초 시도를 중간 실패 시 모두 취소되는 한 작업으로 기록하고, 조건을 채운 공고를 공개한다.
     *
     * 일부 요구사항만 채워진 공고는 공개하지 않으며, 재처리 때도 공개 조건을 다시 계산해 누락된 공개 사실을 복구한다.
     * 공고 ID, 수집 실행 ID, 필수 수집 종류와 원본 기록의 조합이 올바르지 않거나 필수 수집 기록이 없으면 전체 입력을 반영하지 않는다.
     *
     * @param facts 원본 수집 기록을 확인한 뒤 공고별로 확정한 실제 시도 완료 목록
     * @return 입력 공고 중 이번 처리 뒤 현재 공개 상태인 공고 ID. 같은 완료 요청을 다시 처리한 경우도 포함한다.
     */
    fun project(facts: List<BidNoticeUserPublicationFact>): Set<Long>
}

/**
 * 한 공고의 한 필수 수집 항목이 실제로 끝났음을 원본 기록에서 확인한 결과다.
 *
 * @property bidNoticeId 사용자 공개 조건을 채울 서버 내부 공고 ID
 * @property requirementType 실제로 시도한 필수 하위 수집 항목
 * @property outcome 하위 데이터 유무 또는 실제 시도 후 확정된 실패·불명 결과
 * @property evidenceKind 최초 시도를 다시 추적할 수 있는 원본 근거 종류
 * @property evidenceCollectionRunId 실제 시도 기록이 속한 서버 내부 수집 실행 ID
 * @property sourceAttemptedAt 원본 시스템에서 해당 시도가 최종 결과로 확정된 시각
 */
data class BidNoticeUserPublicationFact(
    val bidNoticeId: Long,
    val requirementType: BidNoticeUserPublicationRequirementType,
    val outcome: BidNoticeUserPublicationOutcome,
    val evidenceKind: BidNoticeUserPublicationEvidenceKind,
    val evidenceCollectionRunId: Long,
    val sourceAttemptedAt: OffsetDateTime,
)

/** 사용자 공개 전에 실제 시도가 필요한 하위 수집 항목이다. */
enum class BidNoticeUserPublicationRequirementType {
    LICENSE_LIMIT,
    PARTICIPATION_REGION,
    BASE_AMOUNT,
    PURCHASE_ITEM,
}

/**
 * 실제 시도가 끝난 뒤 사용자 공개 충족 여부와 무관하게 보존하는 공통 결과다.
 * 실패나 결과를 알 수 없는 경우에도 실제 시도가 끝났다는 원본 기록이 있으면 필수 수집을 시도한 것으로 인정한다.
 */
enum class BidNoticeUserPublicationOutcome {
    HAS_ROWS,
    NO_ROWS,
    FAILED,
    UNKNOWN,
}

/** 최초 시도를 나중에 원본 저장소에서 다시 찾기 위한 근거 종류다. */
enum class BidNoticeUserPublicationEvidenceKind {
    ENRICHMENT_STATUS,
    PURCHASE_ITEM_TARGET,
    BASE_AMOUNT_TARGET,
    SOURCE_PAYLOAD_JOB,
}
