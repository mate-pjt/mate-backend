package kr.co.mate.mate_api.application.port.out.matchedbidemail

import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterResult
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailJobStatus
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import java.time.Instant

/**
 * 영구 생성한 작업 중 아직 추천을 준비하지 않은 계정만 공정하게 선택하고 준비 결과를 원자적으로 보관한다.
 * DB 한도 초과·저장소 사용 불가는 호출 실패다. 선택 실패를 대상 없음으로, 기록 실패를 완료로 바꾸지 않는다.
 */
interface MatchedBidEmailPreparationPort {
    /**
     * @param campaignId 최신 회차 ID
     * @param failedBefore 이 시각 이하에 실패한 PENDING만 재선택하는 기준. 첫 시도 작업을 우선한다.
     * @param excludedIds 이번 실행에서 이미 시도한 작업. 저장 실패가 반복돼도 같은 작업을 다시 고르지 않는다.
     * @param limits 선택을 위한 별도 짧은 조회의 DB 한도
     * @return 가장 오래 기다린 작업 ID. 현재 선택 가능한 작업이 없으면 null
     */
    fun nextPending(
        campaignId: Long,
        failedBefore: Instant,
        excludedIds: Set<Long>,
        limits: MatchedBidEmailDatabaseLimits,
    ): Long?

    /**
     * @param jobId 준비할 영구 작업 ID
     * @param limits 이 계정 준비 저장 작업의 DB 한도
     * @return 현재 PENDING 작업. 다른 worker가 준비 중이거나 상태가 바뀌었거나 없으면 null
     * 호출자의 계정별 저장 작업 종료까지 독점하며 잠금/저장소 실패는 호출 실패로 전달한다.
     */
    fun lockPending(
        jobId: Long,
        limits: MatchedBidEmailDatabaseLimits,
    ): MatchedBidEmailPendingJob?

    /**
     * @param accountId 추천 준비 대상 계정 ID
     * @return 지금 ON·ACTIVE·미삭제이면 true. 부재·OFF·비활성이면 false이며 발송 직전에도 별도 재확인이 필요하다.
     */
    fun isEligible(accountId: Long): Boolean

    /**
     * @param command 잠근 PENDING의 전체 조회 조건·결과 또는 추천 없이 끝내는 사유
     * 결과와 상태를 같은 계정별 저장 작업에서 저장한다. 저장 실패나 PENDING 상태 충돌은 호출 실패다.
     */
    fun complete(command: CompleteMatchedBidEmailPreparationCommand)

    /**
     * @param jobId 준비 저장이 rollback된 작업 ID
     * @param failedAt 다음 준비 선택의 대기 간격을 계산할 실패 확인 시각
     * @param limits 이전 준비와 별개인 실패 기록 저장 작업의 DB 한도
     * @return 아직 PENDING에 안전한 오류 코드만 남겼으면 true. 이미 다른 worker가 끝냈으면 false
     * 추천 준비와 별개 저장 작업으로 호출한다. 오류 원문·개인 조건을 저장하지 않고 SMTP 시도 횟수를 소모하지 않는다.
     */
    fun recordFailure(
        jobId: Long,
        failedAt: Instant,
        limits: MatchedBidEmailDatabaseLimits,
    ): Boolean
}

/** 준비 잠금으로 확인한 계정과 고정 회차다. 민감한 계정 상세정보는 읽지 않는다. */
data class MatchedBidEmailPendingJob(
    val id: Long,
    val campaignId: Long,
    val accountId: Long,
    val window: MatchedBidEmailWindow,
)

/** 계정별 조회 전체 결과. null 필터는 추천 전 자격 상실·회차 만료에만 사용한다. */
class CompleteMatchedBidEmailPreparationCommand(
    val jobId: Long,
    val status: MatchedBidEmailJobStatus,
    val filter: PersonalBidNoticeFilterResult?,
    val queriedAt: Instant?,
    val cards: List<MatchedBidEmailCard>,
    val completedAt: Instant,
) {
    init {
        require(
            status in
                setOf(
                    MatchedBidEmailJobStatus.READY,
                    MatchedBidEmailJobStatus.SKIPPED_EMPTY,
                    MatchedBidEmailJobStatus.INELIGIBLE,
                    MatchedBidEmailJobStatus.EXPIRED,
                ),
        )
        require((filter == null) == (queriedAt == null))
        require(if (status == MatchedBidEmailJobStatus.READY) cards.isNotEmpty() && filter != null else cards.isEmpty())
        require(status != MatchedBidEmailJobStatus.SKIPPED_EMPTY || filter != null)
    }

    /** @return 필터·본문을 제외한 작업 식별자와 결과 상태 */
    override fun toString(): String = "CompleteMatchedBidEmailPreparationCommand(jobId=$jobId, status=$status)"
}
