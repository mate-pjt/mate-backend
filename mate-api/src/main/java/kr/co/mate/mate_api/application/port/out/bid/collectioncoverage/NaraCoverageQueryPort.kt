package kr.co.mate.mate_api.application.port.out.bid.collectioncoverage

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import java.time.Instant

/** 한 번의 조회에서 일관되게 읽은 관리 범위·확정 근거·실제 실행이다. */
data class NaraCoverageQuerySnapshot(
    val scopes: List<NaraCoverageManagedScope>,
    val evidence: List<NaraCoverageQueryEvidence>,
    val attempts: List<NaraCoverageQueryAttempt>,
)

/** 요청 접수 출처와 업무 그룹에 귀속된 관리 범위다. */
data class NaraCoverageManagedScope(
    val group: NaraCollectionCoverageGroup,
    val interval: NaraCoverageInterval,
)

/** 전체 run이 실패해도 독립적으로 확정된 그룹 근거다. totalCount는 고유 공고 수가 아닌 응답 행 수다. */
data class NaraCoverageQueryEvidence(
    val runId: Long,
    val group: NaraCollectionCoverageGroup,
    val interval: NaraCoverageInterval,
    val verifiedAt: Instant,
    val pageCount: Int,
    val totalCount: Long,
) {
    val evidenceId: String get() = "$runId:${group.sourceOperation.name}:${group.queryType.name}"
}

/** 실제 run의 시작 순서를 보존한다. legacy는 알려진 업무·조회 기준만 표시하며 근거로 쓰지 않는다. */
data class NaraCoverageQueryAttempt(
    val runId: Long,
    val group: NaraCollectionCoverageGroup,
    val interval: NaraCoverageInterval,
    val status: NaraCollectionRunStatus,
    val startedAt: Instant,
    val legacy: Boolean,
)

/** 원문 재해석이나 상태 변경 없이 실제 행을 제한된 묶음으로 읽는 경계다. */
interface NaraCoverageQueryPort {
    /**
     * 선택한 범위와 그룹에 겹치는 관리 범위, 인증, 실행을 모두 읽는다.
     * @param interval 서울 날짜를 변환한 반개구간
     * @param groups 조회할 명시적 업무·등록/변경 부분집합
     * @param asOf 서버 조회 기준 시각. 그 이후 접수·인증·시작 행은 제외한다.
     * @return 각 목록이 비면 해당 종류의 저장된 행이 없다는 뜻이다. 실패 run의 부분 인증도 포함한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 종류별 10,000행을 초과하면 일부 결과를 반환하지 않고 범위 축소 오류를 낸다.
     */
    fun read(
        interval: NaraCoverageInterval,
        groups: Set<NaraCollectionCoverageGroup>,
        asOf: Instant,
    ): NaraCoverageQuerySnapshot
}

/** 관리 범위의 접수 출처다. 실행 여부와 독립적인 요청 출처도 같은 저장 경계를 쓴다. */
enum class NaraCoverageScopeOrigin { DIRECT_BACKFILL_RUN, BACKFILL_REQUEST }

/** 정상 접수된 범위를 실제 업무 그룹별로 영구 등록하는 출력 경계다. */
interface NaraCoverageManagedScopePort {
    /**
     * 접수 transaction 안에서 범위를 등록한다. 같은 출처 키와 그룹의 같은 범위 재등록은 아무것도 바꾸지 않는다.
     * 실패·중단 이후에도 범위는 유지되며 다른 범위로 같은 멱등 키를 덮어쓰지 않는다.
     * @param origin 접수 주체의 종류
     * @param originKey 서버가 결정한 접수 식별자(최대 200자)
     * @param interval 실제로 접수한 반개구간
     * @param groups 해당 접수에서 선택한 그룹만 전달한다.
     * @param acceptedAt 서버가 접수를 확정한 시각
     * @throws kr.co.mate.mate_api.global.exception.MateException 같은 출처·그룹 키의 범위 변경 시 충돌 오류를 낸다.
     */
    fun registerManagedScope(
        origin: NaraCoverageScopeOrigin,
        originKey: String,
        interval: NaraCoverageInterval,
        groups: Set<NaraCollectionCoverageGroup>,
        acceptedAt: Instant,
    )
}
