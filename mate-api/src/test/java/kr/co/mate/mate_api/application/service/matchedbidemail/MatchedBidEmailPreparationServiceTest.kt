package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterResult
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterSource
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailPreparationLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCampaign
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCampaignPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCandidatePort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPendingJob
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPreparationPort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset

class MatchedBidEmailPreparationServiceTest {
    private val window = MatchedBidEmailWindow(LocalDate.parse("2026-09-06"))
    private val now = window.end.plusSeconds(1800)
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val limits =
        MatchedBidEmailPreparationLimits(
            10,
            10,
            1,
            now.plusSeconds(30),
            MatchedBidEmailDatabaseLimits(Duration.ofSeconds(2), Duration.ofMillis(100)),
        )
    private val campaigns = mock(MatchedBidEmailCampaignPort::class.java)
    private val jobs = mock(MatchedBidEmailPreparationPort::class.java)
    private val campaignService = mock(MatchedBidEmailCampaignService::class.java)
    private val accountService = mock(MatchedBidEmailAccountPreparationService::class.java)
    private val service = MatchedBidEmailPreparationService(campaigns, jobs, campaignService, accountService, clock)

    @Test
    fun `실패 기록도 실패한 계정을 같은 실행에서 제외하고 다른 계정 준비를 계속한다`() {
        `when`(campaigns.find(window, limits.database)).thenReturn(MatchedBidEmailCampaign(1, window, 2, 2, true))
        `when`(jobs.nextPending(1, now.minusSeconds(30), emptySet(), limits.database)).thenReturn(10)
        `when`(jobs.nextPending(1, now.minusSeconds(30), setOf(10), limits.database)).thenReturn(11)
        `when`(jobs.nextPending(1, now.minusSeconds(30), setOf(10, 11), limits.database)).thenReturn(null)
        doThrow(IllegalStateException("safe test failure")).`when`(accountService).prepare(10, limits)
        doThrow(IllegalStateException("safe record timeout")).`when`(accountService).recordFailure(10, limits.database)
        `when`(accountService.prepare(11, limits)).thenReturn(true)
        val result = service.prepare(limits)
        assertThat(result.prepared).isEqualTo(1)
        assertThat(result.failed).isEqualTo(1)
        assertThat(result.failureRecordingFailed).isEqualTo(1)
        verify(accountService).recordFailure(10, limits.database)
        verify(accountService).prepare(11, limits)
    }

    @Test
    fun `이미 소진된 상위 실행 예산은 준비에서 새로 시작하지 않는다`() {
        assertThat(service.prepare(limits.copy(deadline = now)).campaignId).isNull()
        verifyNoInteractions(campaigns, jobs, campaignService, accountService)
    }

    @Test
    fun `후보 일부 조회 뒤 공유 예산이 끝나면 부분 카드를 저장하지 않고 PENDING을 남긴다`() {
        val readingClock = mock(Clock::class.java)
        `when`(readingClock.instant()).thenReturn(now, now, now, limits.deadline)
        val filters = mock(PersonalBidNoticeFilterUseCase::class.java)
        val candidates =
            MatchedBidEmailCandidatePort {
                listOf(
                    MatchedBidEmailCard(
                        100,
                        "공고",
                        BidType.CONSTRUCTION,
                        null,
                        null,
                        null,
                        listOf(MatchedBidEmailClassification(null, null)),
                    ),
                )
            }
        val account = MatchedBidEmailAccountPreparationService(jobs, campaigns, filters, candidates, readingClock)
        `when`(jobs.lockPending(10, limits.database)).thenReturn(MatchedBidEmailPendingJob(10, 1, 2, window))
        `when`(jobs.isEligible(2)).thenReturn(true)
        `when`(
            filters.get(2),
        ).thenReturn(PersonalBidNoticeFilterResult(PersonalBidNoticeFilterSource.SAVED, 1, false, PersonalBidNoticeFilter.empty()))
        `when`(campaigns.candidateIds(1, 0, 1)).thenReturn(setOf(100))
        assertThat(account.prepare(10, limits)).isFalse()
        assertThat(
            org.mockito.Mockito
                .mockingDetails(jobs)
                .invocations
                .none { it.method.name == "complete" },
        ).isTrue()
        verify(campaigns).candidateIds(1, 0, 1)
    }
}
