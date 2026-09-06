package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailPreparationLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailPreparationResult
import kr.co.mate.mate_api.application.port.input.matchedbidemail.PrepareMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCampaignPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPreparationPort
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import org.springframework.stereotype.Service
import java.time.Clock

/** 실행 전체에 transaction을 두지 않는다. 회차·열거·각 계정 준비가 각각 끝난 뒤 다음 저장을 호출한다. */
@Service
class MatchedBidEmailPreparationService(
    private val campaigns: MatchedBidEmailCampaignPort,
    private val jobs: MatchedBidEmailPreparationPort,
    private val campaignService: MatchedBidEmailCampaignService,
    private val accountService: MatchedBidEmailAccountPreparationService,
    private val clock: Clock,
) : PrepareMatchedBidEmailUseCase {
    override fun prepare(limits: MatchedBidEmailPreparationLimits): MatchedBidEmailPreparationResult {
        val startedAt = clock.instant()
        if (!startedAt.isBefore(limits.deadline)) return MatchedBidEmailPreparationResult(null, 0, 0, 0)
        val window = MatchedBidEmailWindow.latestAt(startedAt)
        // 계정 상한을 공개 잠금 밖에서 읽어 전달한다. 기존 회차는 처음 저장한 상한과 후보를 그대로 사용한다.
        val campaign =
            campaigns.find(window, limits.database)
                ?: campaignService.create(window, campaigns.accountUpperBound(limits.database), limits.database)
                ?: return MatchedBidEmailPreparationResult(null, 0, 0, 0)
        if (clock.instant().isBefore(limits.deadline)) campaignService.enumerate(campaign.id, limits.accountCount, limits.database)
        val attempted = mutableSetOf<Long>()
        var prepared = 0
        var failed = 0
        var recordingFailed = 0
        while (attempted.size < limits.preparationCount &&
            clock.instant().isBefore(limits.deadline) &&
            window.canStartAt(clock.instant())
        ) {
            // 실패 작업은 30초 쉬게 하고 이번 실행에서 이미 고른 작업은 제외한다. 미시도 작업은 실패 작업보다 먼저 고른다.
            val jobId = jobs.nextPending(campaign.id, clock.instant().minusSeconds(30), attempted, limits.database) ?: break
            attempted += jobId
            try {
                if (accountService.prepare(jobId, limits)) prepared++
            } catch (_: Exception) {
                failed++
                // 계정 준비 rollback을 먼저 끝낸 뒤 안전한 실패 종류만 별도로 기록하고 다음 계정으로 넘어간다.
                try {
                    accountService.recordFailure(jobId, limits.database)
                } catch (_: Exception) {
                    recordingFailed++
                }
            }
        }
        return MatchedBidEmailPreparationResult(campaign.id, prepared, failed, recordingFailed)
    }
}
