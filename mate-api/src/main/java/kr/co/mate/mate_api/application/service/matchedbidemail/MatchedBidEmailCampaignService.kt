package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.out.matchedbidemail.CreateMatchedBidEmailCampaignCommand
import kr.co.mate.mate_api.application.port.out.matchedbidemail.EnumerateMatchedBidEmailAccountsCommand
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCampaign
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCampaignPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 공개 후보 복사와 계정 작업 열거를 서로 다른 짧은 저장 작업으로 분리한다. */
@Service
class MatchedBidEmailCampaignService(
    private val campaigns: MatchedBidEmailCampaignPort,
    private val clock: Clock,
) {
    /**
     * @param window 준비할 최신 회차
     * @param accountUpperBound 공개 잠금 밖에서 관찰한 계정 상한, 계정 부재 시 0
     * @param limits 이번 후보 복사의 DB 한도
     * @return 이미 저장한 회차 또는 새 회차. 잠금 대기 중 만료됐으면 null이며 아무 후보도 저장하지 않는다.
     * 저장소 실패는 회차와 후보 전체를 취소한 뒤 호출자에게 전달한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun create(
        window: MatchedBidEmailWindow,
        accountUpperBound: Long,
        limits: MatchedBidEmailDatabaseLimits,
    ): MatchedBidEmailCampaign? {
        require(accountUpperBound >= 0)
        campaigns.lockPublications(limits)
        // 기존 공개 저장의 종료를 확인한 뒤 시각을 읽고, 아직 최신 회차일 때만 후보 ID를 복사한다.
        val now = clock.instant()
        if (!window.canStartAt(now)) return null
        return campaigns.create(CreateMatchedBidEmailCampaignCommand(window, accountUpperBound, now))
    }

    /**
     * @param campaignId 영구 계정 작업을 생성할 회차 ID
     * @param accountCount 이번 저장에서 생성할 양수 최대 계정 수
     * @param limits 이번 열거 저장의 DB 한도
     * 완료·만료된 회차는 바꾸지 않는다. 생성 실패 시 PENDING 묶음과 cursor를 함께 취소해 계정을 건너뛰지 않는다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun enumerate(
        campaignId: Long,
        accountCount: Int,
        limits: MatchedBidEmailDatabaseLimits,
    ) {
        require(accountCount > 0)
        val campaign = campaigns.lockForEnumeration(campaignId, limits) ?: return
        if (campaign.enumerationCompleted || !campaign.window.canStartAt(clock.instant())) return
        // 남은 ON 계정들을 확인하고 복구할 작업을 먼저 만든 뒤, 그 위치까지 읽었다고 기록한다.
        val ids = campaigns.eligibleAccounts(campaign, accountCount)
        campaigns.createPendingAndAdvance(EnumerateMatchedBidEmailAccountsCommand(campaign, ids, ids.size < accountCount, clock.instant()))
    }
}
