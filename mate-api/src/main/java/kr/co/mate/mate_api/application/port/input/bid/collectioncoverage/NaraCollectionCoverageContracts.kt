package kr.co.mate.mate_api.application.port.input.bid.collectioncoverage

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageAssessment
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageCheck
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageReason
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import java.time.OffsetDateTime

/** HTTP 표현과 분리한 실행 생성용 완료 증거 계획이다. */
data class NaraCollectionCoveragePlanCommand(
    val version: Int,
    val windowStart: OffsetDateTime,
    val windowEndExclusive: OffsetDateTime,
    val pageSize: Int,
    val expectedGroups: List<NaraCollectionCoverageGroupCommand>,
) {
    /**
     * 입력 계획의 중복과 원본 API 시간 경계를 검증한다.
     * @return 시각을 UTC instant로 정규화한 불변 계획이다.
     * @throws MateException 지원하지 않는 version·group·기간·page size이면 400이다.
     */
    fun toPlan(): NaraCollectionCoveragePlan =
        try {
            val groups = expectedGroups.map { NaraCollectionCoverageGroup(it.sourceOperation, it.queryType) }
            require(groups.distinct().size == groups.size)
            NaraCollectionCoveragePlan(version, windowStart.toInstant(), windowEndExclusive.toInstant(), pageSize, groups.toSet())
        } catch (_: IllegalArgumentException) {
            throw MateException(NaraCollectionCoverageErrorCode.INVALID_PLAN)
        }
}

/** 실행에서 기대하는 업무별 등록일 또는 변경일 조회 그룹이다. */
data class NaraCollectionCoverageGroupCommand(
    val sourceOperation: NaraSourceOperation,
    val queryType: NaraBidNoticeQueryType,
)

/** 실제 저장된 수집 계획의 생성 응답이다. 클라이언트는 source 호출 전에 이 값으로 지원 버전과 경계를 확인한다. */
data class NaraCollectionCoveragePlanResult(
    val version: Int,
    val windowStart: OffsetDateTime,
    val windowEndExclusive: OffsetDateTime,
    val pageSize: Int,
    val expectedGroups: List<NaraCollectionCoveragePlannedGroupResult>,
)

/** 수락된 조회 계획에서 읽은 업무·조회 기준 조합이다. */
data class NaraCollectionCoveragePlannedGroupResult(
    val sourceOperation: NaraSourceOperation,
    val queryType: NaraBidNoticeQueryType,
)

/** 원문·공고 식별자를 노출하지 않는 application 조회 결과다. checkedAt은 snapshot 시각이며 verifiedAt은 모든 예상 그룹이 확정된 시각이다. */
data class NaraCollectionCoverageResult(
    val status: NaraCollectionCoverageStatus,
    val queryProof: NaraCollectionCoverageCheck,
    val normalization: NaraCollectionCoverageCheck,
    val reason: NaraCollectionCoverageReason?,
    val checkedAt: OffsetDateTime,
    val verifiedAt: OffsetDateTime?,
    val groups: List<NaraCollectionCoverageGroupResult>,
)

/** group별 응답 수와 저장 상태다. null 건수는 아직 해당 group의 응답 근거가 없음을 뜻한다. */
data class NaraCollectionCoverageGroupResult(
    val sourceOperation: NaraSourceOperation,
    val queryType: NaraBidNoticeQueryType,
    val queryProof: NaraCollectionCoverageCheck,
    val normalization: NaraCollectionCoverageCheck,
    val reason: NaraCollectionCoverageReason?,
    val expectedPageCount: Int?,
    val receivedPageCount: Int,
    val totalCount: Long?,
)

/**
 * 도메인 판정을 application 조회 결과로 옮긴다.
 * @receiver 해당 run의 현재 근거 판정이다.
 * @param checkedAt Clock으로 얻은 현재 확인 시각이다.
 * @param verifiedAt 완료와 함께 저장된 확정 시각이며 미확정은 null이다.
 * @return 원문 내용을 포함하지 않는 호출자용 결과다.
 */
fun NaraCollectionCoverageAssessment.toResult(
    checkedAt: OffsetDateTime,
    verifiedAt: OffsetDateTime?,
): NaraCollectionCoverageResult =
    NaraCollectionCoverageResult(
        status,
        queryProof,
        normalization,
        reason,
        checkedAt,
        verifiedAt,
        groups.map {
            NaraCollectionCoverageGroupResult(
                it.group.sourceOperation,
                it.group.queryType,
                it.queryProof,
                it.normalization,
                it.reason,
                it.expectedPageCount,
                it.receivedPageCount,
                it.totalCount,
            )
        },
    )
