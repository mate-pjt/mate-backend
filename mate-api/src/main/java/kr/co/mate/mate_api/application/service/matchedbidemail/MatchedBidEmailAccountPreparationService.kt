package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailPreparationLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.CompleteMatchedBidEmailPreparationCommand
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCampaignPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCandidatePort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCandidateQuery
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPreparationPort
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCards
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailJobStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 한 계정의 조건과 전체 추천을 한 번에 저장한다. 실패 rollback이 다른 계정의 준비에 전파되지 않게 분리한다. */
@Service
class MatchedBidEmailAccountPreparationService(
    private val jobs: MatchedBidEmailPreparationPort,
    private val campaigns: MatchedBidEmailCampaignPort,
    private val filters: PersonalBidNoticeFilterUseCase,
    private val candidates: MatchedBidEmailCandidatePort,
    private val clock: Clock,
) {
    /**
     * @param jobId 이번에 선택한 영구 PENDING 작업 ID
     * @param limits 후보 조회 묶음 크기와 계정별 DB 한도
     * @return 이 호출이 준비 또는 건너뛰기 결과를 저장했으면 true. 다른 작업자가 확보·완료했거나 공유 예산이 끝났으면 false
     * 조건 조회·직렬화·저장 오류는 전체 계정 준비를 rollback한다. 호출자는 밖에서 실패 기록 후 다른 계정을 계속한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun prepare(
        jobId: Long,
        limits: MatchedBidEmailPreparationLimits,
    ): Boolean {
        val job = jobs.lockPending(jobId, limits.database) ?: return false
        val now = clock.instant()
        if (!now.isBefore(limits.deadline)) return false
        val rejection =
            when {
                !job.window.canStartAt(now) -> MatchedBidEmailJobStatus.EXPIRED
                !jobs.isEligible(job.accountId) -> MatchedBidEmailJobStatus.INELIGIBLE
                else -> null
            }
        if (rejection != null) {
            jobs.complete(CompleteMatchedBidEmailPreparationCommand(job.id, rejection, null, null, emptyList(), clock.instant()))
            return true
        }

        // 현재 적용 조건을 한 번 확인하고, 고정 후보를 끝까지 읽어 모든 추천 분류를 만든다. 공개 테이블 잠금은 이미 끝났다.
        val filter = filters.get(job.accountId)
        val queriedAt = clock.instant()
        val rows = mutableListOf<MatchedBidEmailCard>()
        var afterId = 0L
        while (true) {
            // 전체 후보를 마치기 전에 공유 예산이 끝나면 아무 카드도 저장하지 않고 PENDING을 다음 실행에 남긴다.
            if (!clock.instant().isBefore(limits.deadline)) return false
            val ids = campaigns.candidateIds(job.campaignId, afterId, limits.candidateChunkSize)
            if (ids.isEmpty()) break
            rows += candidates.find(MatchedBidEmailCandidateQuery(ids, filter.filter, queriedAt))
            afterId = ids.max()
        }
        val cards = MatchedBidEmailCards.group(rows)
        val completedAt = clock.instant()
        if (!completedAt.isBefore(limits.deadline)) return false
        // 준비 도중 만료되면 새 발송 근거를 만들지 않는다. 부분 결과 대신 전체 카드와 조건을 같이 넘긴다.
        val status =
            when {
                !job.window.canStartAt(completedAt) -> MatchedBidEmailJobStatus.EXPIRED
                cards.isEmpty() -> MatchedBidEmailJobStatus.SKIPPED_EMPTY
                else -> MatchedBidEmailJobStatus.READY
            }
        jobs.complete(
            CompleteMatchedBidEmailPreparationCommand(
                job.id,
                status,
                filter,
                queriedAt,
                if (status == MatchedBidEmailJobStatus.READY) cards else emptyList(),
                completedAt,
            ),
        )
        return true
    }

    /**
     * @param jobId 추천 준비가 rollback된 작업 ID
     * @param limits 별도 실패 기록 저장의 DB 대기·실행 한도
     * @return 여전히 PENDING이라 실패 대기 시각을 기록했으면 true, 이미 완료됐다면 false
     * 실패 원문을 전달하지 않는다. 저장 자체가 실패하면 호출자가 집계하고 기존 PENDING을 보존한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recordFailure(
        jobId: Long,
        limits: MatchedBidEmailDatabaseLimits,
    ): Boolean = jobs.recordFailure(jobId, clock.instant(), limits)
}
