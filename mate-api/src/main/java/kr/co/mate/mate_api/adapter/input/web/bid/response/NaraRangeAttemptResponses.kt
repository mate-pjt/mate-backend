package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPageSnapshot
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptProgressResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeClaimBindingResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalResult
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import java.time.Instant
import java.time.ZoneOffset

/** 최초 claim 결과다. request/target/attempt 및 generation은 십진 문자열, 기존 runId만 JSON number다. */
data class NaraRangeAttemptClaimResponse(
    val requestId: String,
    val targetId: String,
    val attemptId: String,
    val attemptNumber: Int,
    val dagRunId: String,
    val coveragePlan: NaraCollectionCoveragePlanResponse,
    val attemptStatus: String,
    val runId: Long?,
    val preparedAt: Instant,
    val queueDeadlineAt: Instant,
    val claim: NaraRangeClaimResponse?,
    val claimValidity: String,
    val asOf: Instant,
    val currentLeaseExpiresAt: Instant?,
    val collectionProfile: String,
    val expectedOperations: List<String>,
)

/** leaseExpiresAt는 최초 값이며 갱신된 currentLeaseExpiresAt와 다르다. key는 인증 비밀이 아닌 멱등 identity다. */
data class NaraRangeClaimResponse(
    val claimKey: String,
    val generation: String,
    val claimedAt: Instant,
    val leaseExpiresAt: Instant,
    val processingDeadlineAt: Instant,
)

/**
 * 마지막 수락 응답과 현재 판정을 구별하며 모든 Long identity/sequence는 문자열로 보존한다.
 * 마지막 한 개만 복원하므로 grantedLeaseExpiresAt와 currentLeaseExpiresAt는 같고 currentValidity만 현재 판정이다.
 */
data class NaraRangeLeaseRenewalResponse(
    val attemptId: String,
    val generation: String,
    val renewalSequence: String,
    val renewalKey: String,
    val grantedAt: Instant,
    val grantedLeaseExpiresAt: Instant,
    val replay: Boolean,
    val currentLeaseExpiresAt: Instant,
    val currentValidity: String,
    val asOf: Instant,
)

/** 같은 읽기 시점의 연결·현황이다. PREPARED의 null 필드는 생략하지 않고 실제 실행 부재로 표시한다. */
data class NaraRangeAttemptProgressResponse(
    val requestId: String,
    val targetId: String,
    val attemptId: String,
    val attemptNumber: Int,
    val dagRunId: String,
    val attemptStatus: String,
    val targetStatus: String,
    val isCurrentAttempt: Boolean,
    val coveragePlan: NaraCollectionCoveragePlanResponse,
    val preparedAt: Instant,
    val queueDeadlineAt: Instant,
    val runId: Long?,
    val claim: NaraRangeClaimResponse?,
    val lease: NaraRangeProgressLeaseResponse?,
    val currentValidity: String,
    val asOf: Instant,
    val acceptedPageSnapshot: NaraRangeAcceptedPageSnapshotResponse?,
    val collectionProfile: String,
    val expectedOperations: List<String>,
    val operationStates: List<NaraRangeOperationStateResponse>?,
)

/** lastRenewalSequence만 "0"일 수 있다. next는 Long 최댓값이면 null이며 신규 갱신 수락이 아니다. */
data class NaraRangeProgressLeaseResponse(
    val currentLeaseExpiresAt: Instant,
    val lastRenewalSequence: String,
    val lastRenewalKey: String?,
    val lastRenewedAt: Instant?,
    val nextRenewalSequence: String?,
)

/** 원문·요청 key·행 배열 없는 실제 접수 현황이며 query completeness 인증은 아니다. */
data class NaraRangeAcceptedPageSnapshotResponse(
    val runId: Long,
    val coveragePlan: NaraCollectionCoveragePlanResponse,
    val operationStatus: String,
    val groups: List<NaraRangeAcceptedPageGroupResponse>,
)

/** 고정 group 이름 순서와 pageNo 오름차순이다. 빈 pages는 진행 중인 원문 저장의 종료 증거가 아니다. */
data class NaraRangeAcceptedPageGroupResponse(
    val group: NaraCollectionCoveragePlannedGroupResponse,
    val pages: List<NaraRangeAcceptedPageResponse>,
)

/** totalCount는 그 응답의 행 수이며 서로 다른 페이지의 drift를 정상이라고 인증하지 않는다. */
data class NaraRangeAcceptedPageResponse(
    val pageNo: Int,
    val totalCount: Long,
    val itemCount: Int,
    val normalizationStatus: String,
)

/**
 * 최초 claim과 현재 lease를 서로 다른 필드로 직렬화한다.
 * @receiver application이 복원하거나 처음 연결한 실제 시도다.
 * @return identity 정밀도를 보존하고 nullable 키를 유지하는 HTTP 결과다.
 */
fun NaraRangeAttemptResult.toResponse(): NaraRangeAttemptClaimResponse =
    NaraRangeAttemptClaimResponse(
        requestId.toString(),
        targetId.toString(),
        attemptId.toString(),
        attemptNumber,
        dagRunId,
        coveragePlan.rangePlanResponse(),
        attemptStatus.name,
        runId,
        preparedAt,
        queueDeadlineAt,
        claim?.rangeClaimResponse(),
        claimValidity.name,
        asOf,
        currentLeaseExpiresAt,
        collectionProfile.name,
        collectionProfile.expectedOperations(coveragePlan.expectedGroups.map { it.sourceOperation.bidType }.toSet()).map { it.name },
    )

/**
 * 갱신 수락 결과와 현재 상태를 명시적인 HTTP 필드로 바꾼다.
 * @receiver 마지막 수락 원값과 현재 상태다.
 * @return 64비트 순서를 손실 없는 문자열로 표현한 결과다.
 */
fun NaraRangeLeaseRenewalResult.toResponse(): NaraRangeLeaseRenewalResponse =
    NaraRangeLeaseRenewalResponse(
        attemptId.toString(),
        generation.toString(),
        renewalSequence.toString(),
        renewalKey.toString(),
        grantedAt,
        grantedLeaseExpiresAt,
        replay,
        currentLeaseExpiresAt,
        currentValidity.name,
        asOf,
    )

/**
 * 같은 snapshot의 실제 연결과 접수 페이지를 HTTP 전용 모델로 바꾼다.
 * @receiver application이 plan/run 연결을 검산한 읽기 결과다.
 * @return PREPARED의 부재는 null, 접수 안 된 그룹은 빈 pages이며 가상 값을 만들지 않는다.
 */
fun NaraRangeAttemptProgressResult.toResponse(): NaraRangeAttemptProgressResponse =
    NaraRangeAttemptProgressResponse(
        requestId.toString(),
        targetId.toString(),
        attemptId.toString(),
        attemptNumber,
        dagRunId,
        attemptStatus.name,
        targetStatus.name,
        isCurrentAttempt,
        coveragePlan.rangePlanResponse(),
        preparedAt,
        queueDeadlineAt,
        runId,
        claim?.rangeClaimResponse(),
        lease?.let {
            NaraRangeProgressLeaseResponse(
                it.currentLeaseExpiresAt,
                it.lastRenewalSequence.toString(),
                it.lastRenewalKey?.toString(),
                it.lastRenewedAt,
                it.nextRenewalSequence?.toString(),
            )
        },
        currentValidity.name,
        asOf,
        acceptedPageSnapshot?.rangeSnapshotResponse(),
        collectionProfile.name,
        collectionProfile.expectedOperations(coveragePlan.expectedGroups.map { it.sourceOperation.bidType }.toSet()).map { it.name },
        operationStates?.map { NaraRangeOperationStateResponse(it.operation.name, it.status.name) },
    )

/** 계획의 집합을 안정된 source/query 이름 순서와 UTC 경계로 표시한다. */
private fun NaraCollectionCoveragePlan.rangePlanResponse() =
    NaraCollectionCoveragePlanResponse(
        version,
        windowStart.atOffset(ZoneOffset.UTC),
        windowEndExclusive.atOffset(ZoneOffset.UTC),
        pageSize,
        expectedGroups
            .sortedWith(compareBy({ it.sourceOperation.name }, { it.queryType.name }))
            .map { NaraCollectionCoveragePlannedGroupResponse(it.sourceOperation.name, it.queryType.name) },
    )

private fun NaraRangeClaimBindingResult.rangeClaimResponse() =
    NaraRangeClaimResponse(claimKey.toString(), generation.toString(), claimedAt, leaseExpiresAt, processingDeadlineAt)

private fun NaraRangeAcceptedPageSnapshot.rangeSnapshotResponse() =
    NaraRangeAcceptedPageSnapshotResponse(
        runId,
        coveragePlan.rangePlanResponse(),
        operationStatus.name,
        groups.map { group ->
            NaraRangeAcceptedPageGroupResponse(
                NaraCollectionCoveragePlannedGroupResponse(
                    group.group.sourceOperation.name,
                    group.group.queryType.name,
                ),
                group.pages.map {
                    NaraRangeAcceptedPageResponse(it.pageNo, it.totalCount, it.itemCount, it.normalizationStatus.name)
                },
            )
        },
    )
