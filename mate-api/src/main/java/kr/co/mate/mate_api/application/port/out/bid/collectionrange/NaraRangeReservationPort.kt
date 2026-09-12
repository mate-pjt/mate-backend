package kr.co.mate.mate_api.application.port.out.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeTargetResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeRequestSaveCommand
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlannedInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningSnapshot
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import java.time.Instant

/** 키 재전달의 같은 본문 여부와 최초 응답을 한 번에 확인한다. hash를 HTTP에 노출하지 않는다. */
data class NaraRangeStoredRequest(
    val result: NaraRangeRequestResult,
    val bodyFingerprint: String,
)

/** 잠금 아래 센 주체별 신규·활성 요청이다. 원천 API 호출 수와 관계없다. */
data class NaraRangeAdmissionCounts(
    val recentRequests: Long,
    val activeRequests: Long,
)

/** primary DB의 커밋된 접수 본문을 읽는 경계다. */
interface NaraRangeRequestLookupPort {
    /**
     * 요청 키의 최초 커밋 결과를 읽는다.
     * @param requestKey 정규화 UUID 키다.
     * @return 아직 커밋된 요청이 없으면 null이다. 진행 중 최초 접수의 실패 확정은 아니다.
     */
    fun findByKey(requestKey: String): NaraRangeStoredRequest?

    /**
     * 실제 ID의 접수 본문을 읽는다.
     * @param requestId 양수 요청 ID다.
     * @return 저장된 요청 또는 없으면 null이다.
     */
    fun findById(requestId: Long): NaraRangeStoredRequest?
}

/** 현재 transaction의 snapshot과 isolation을 따르는 bounded 계획 자료 읽기다. */
fun interface NaraRangePlanningSnapshotPort {
    /**
     * 실제 인증·실패 정책·현재 예약을 각각 한 번의 bounded 조회로 읽는다.
     * @param selection 명시적 그룹·실제 기간이다.
     * @param asOf 잠금 뒤 얻은 서버 시각이다. 미래 인증을 현재 완료로 사용하지 않는다.
     * @return 각 목록이 비면 그 종류의 저장된 근거가 없는 것이다. legacy를 추정하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 종류별 10,000행 초과 시 전체 거절한다.
     */
    fun read(
        selection: NaraRangeSelection,
        asOf: Instant,
    ): NaraRangePlanningSnapshot
}

/** 접수 transaction 안에서만 호출한다. actor→정렬 group 이후에 실제 저장을 수행한다. */
interface NaraRangeReservationPort {
    /**
     * 같은 인증 주체의 접수 검사를 직렬화한다.
     * @param actor 보안 경계가 확인한 service principal이다.
     */
    fun lockActor(actor: String)

    /**
     * 현재 주체의 접수 횟수를 집계한다.
     * @param actor 이미 잠근 인증 주체다.
     * @param asOf 이번 quota 검사 시각이다. 이전 잠금 대기 전 시각을 재사용하지 않는다.
     * @return 최근60초 신규 수와 활성 target이 남은 ACCEPTED 요청 수다.
     */
    fun countAdmission(
        actor: String,
        asOf: Instant,
    ): NaraRangeAdmissionCounts

    /**
     * 모든 관련 그룹을 고정 순서로 잠근다.
     * @param groups 명시적 지원 그룹 부분집합이다.
     */
    fun lockGroups(groups: Set<NaraCollectionCoverageGroup>)

    /**
     * global requestKey의 insert 승자를 결정한다. 기존 본문은 덮어쓰지 않는다.
     * @param command 잠금 아래 검증한 불변 접수 자료다.
     * @return 신규 ID면 승자이며 null이면 다른 접수가 이 키를 먼저 저장했다. caller가 기존 본문을 대조해야 한다.
     */
    fun insertRequest(command: NaraRangeRequestSaveCommand): Long?

    /**
     * insert 승자의 전체 접수 구간과 실제 target·그룹 예약을 저장한다.
     * @param requestId 이번 transaction이 새로 만든 요청 ID다.
     * @param plan 상한을 통과한 불변 접수 계획이다.
     * @param queueDeadlineAt 최초 접수 시각+당시 설정으로 고정한 큐 기한이다. 자동 해제하지 않는다.
     */
    fun savePlan(
        requestId: Long,
        plan: NaraRangeRequestPlan,
        queueDeadlineAt: Instant,
    )
}

/** 영속된 접수 당시 계획을 페이지로 복원하며 현재 근거로 재계산하지 않는다. */
interface NaraRangeRequestQueryPort {
    /**
     * 최근 접수 순서로 요청 목록을 읽는다.
     * @param query 검증된 0기준 페이지다.
     * @return 실제 요청과 전체 수다. 빈 items도 정상이다.
     */
    fun list(query: NaraRangePageQuery): NaraRangePageResult<NaraRangeRequestResult>

    /**
     * 요청의 실제 target을 접수 순서로 읽는다.
     * @param requestId 존재를 확인한 요청 ID다.
     * @param query 검증된 target 페이지다.
     * @return 실행 시도 없는 QUEUED도 그대로 반환한다.
     */
    fun targets(
        requestId: Long,
        query: NaraRangePageQuery,
    ): NaraRangePageResult<NaraRangeTargetResult>

    /**
     * 요청의 불변 선택·분류 구간을 접수 순서로 읽는다.
     * @param requestId 존재를 확인한 요청 ID다.
     * @param query 검증된 구간 페이지다.
     * @return 해당 페이지와 전체 접수 구간 수다.
     */
    fun intervals(
        requestId: Long,
        query: NaraRangePageQuery,
    ): NaraRangePageResult<NaraRangePlannedInterval>
}
