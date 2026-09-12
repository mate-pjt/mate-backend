package kr.co.mate.mate_api.application.port.out.bid.collectioncoverage

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageEvidence
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageMetadata
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import java.time.OffsetDateTime

/** 실행 생성 transaction의 불변 계획과 현재 페이지 증거를 저장·조회하는 경계다. */
interface NaraCollectionCoveragePort {
    /**
     * 실행에 명시적으로 저장된 계획을 읽는다.
     * @param runId 수집 실행 식별자다.
     * @return 계획이 없는 legacy 실행이면 null이다.
     */
    fun findPlan(runId: Long): NaraCollectionCoveragePlan?

    /**
     * 신규 실행과 같은 transaction에서 계획을 저장한다.
     * @param runId 현재 transaction이 새로 만든 실행이다.
     * @param plan 생성 이후 바뀌지 않는 명시적 조회 계획이다.
     */
    fun savePlan(
        runId: Long,
        plan: NaraCollectionCoveragePlan,
    )

    /**
     * 전체 원문 대신 typed metadata와 현재 Job 상태를 읽는다.
     * @param runId 조회할 실행 식별자다.
     * @return legacy이면 plan이 null이며 pages는 비어 있다.
     */
    fun findSnapshot(runId: Long): NaraCollectionCoverageSnapshot
}

/** 목록 원문을 수락한 transaction 안에서 증거를 고정한다. legacy는 아무 증거도 소급 생성하지 않는다. */
interface NaraCollectionCoveragePagePort {
    /**
     * 이미 접수된 페이지를 다른 request key 또는 내용으로 대체할 수 있는지 검증한다.
     * @param runId run→operation 잠금을 획득한 실행이다.
     * @param requestKey 원문의 전달 멱등 키다.
     * @param metadata transaction 진입 전에 준비한 원문 증거다.
     * @throws kr.co.mate.mate_api.global.exception.MateException opt-in 페이지 identity 또는 내용 충돌이면 409다.
     */
    fun validatePageIdentity(
        runId: Long,
        requestKey: String,
        metadata: NaraCollectionCoveragePageMetadata,
    )

    /**
     * 원문과 Job이 모두 새로 저장된 같은 transaction에서 metadata를 기록한다.
     * @param runId 원문을 소유한 실행이다.
     * @param payloadId 수락된 불변 원문 식별자다.
     * @param jobId 원문에 연결된 처리 Job 식별자다.
     * @param metadata 해당 원문에서 미리 추출한 증거다.
     */
    fun saveAcceptedPage(
        runId: Long,
        payloadId: Long,
        jobId: Long,
        metadata: NaraCollectionCoveragePageMetadata,
    )
}

/** 기존 완료 잠금 안에서 증거 확인과 성공 근거 저장을 담당한다. */
interface NaraCollectionCoverageCompletionPort {
    /**
     * 현재 증거가 모두 완료되었을 때만 확정 기록을 저장한다.
     * @param runId 호출자가 run→operation 잠금을 이미 획득한 실행이다.
     * @param completedAt Clock으로 얻은 완료 확정 시각이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 미완료·잘못된 증거는 각각 NCC004/NCC005로 거절한다. legacy는 통과한다.
     */
    fun completeAfterOperationLock(
        runId: Long,
        completedAt: OffsetDateTime,
    )

    /**
     * 실행 실패로 접수를 봉인하는 transaction에서 이미 완료된 그룹 근거만 보존한다.
     * @param runId 호출자가 run→operation 잠금을 확보한 실패 대상 실행이다.
     * @param failedAt 실패 보고를 확정하는 서버 Clock 시각이다.
     * 처리 중·실패 그룹은 소급 인증하지 않는다. legacy는 아무 기록도 추가하지 않는다.
     */
    fun recordVerifiedGroupsAfterOperationLock(
        runId: Long,
        failedAt: OffsetDateTime,
    )
}

/** 큰 원문 JSON을 포함하지 않는 현재 실행의 조회 snapshot이다. */
data class NaraCollectionCoverageSnapshot(
    val plan: NaraCollectionCoveragePlan?,
    val pages: List<NaraCollectionCoveragePageEvidence>,
    val verifiedAt: OffsetDateTime?,
    val limitExceeded: Boolean = false,
)
