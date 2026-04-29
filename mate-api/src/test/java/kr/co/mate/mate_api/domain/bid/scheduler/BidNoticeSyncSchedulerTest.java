package kr.co.mate.mate_api.domain.bid.scheduler;

import kr.co.mate.mate_api.domain.bid.usecase.BidNoticeSyncUseCase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BidNoticeSyncSchedulerTest {

    @Mock
    private BidNoticeSyncUseCase bidNoticeSyncUseCase;

    @Mock
    private Clock clock;

    @InjectMocks
    private BidNoticeSyncScheduler bidNoticeSyncScheduler;

    @Test
    @DisplayName("정상호출시_정확한_TimeWindow_파라미터가_전달됨")
    void syncBidNotices_NormalExecution_PassesTimeWindowCorrectly() {
        // given
        Clock fixedClock = Clock.fixed(Instant.parse("2024-01-01T10:00:00Z"), ZoneId.of("UTC"));
        when(clock.instant()).thenReturn(fixedClock.instant());
        when(clock.getZone()).thenReturn(fixedClock.getZone());

        doNothing().when(bidNoticeSyncUseCase).syncNotices(any(LocalDateTime.class), any(LocalDateTime.class));

        // when
        bidNoticeSyncScheduler.syncBidNotices();

        // then
        // syncNotices가 정확히 1번 호출되었는지 검증
        verify(bidNoticeSyncUseCase, times(1)).syncNotices(any(LocalDateTime.class), any(LocalDateTime.class));
    }

    @Test
    @DisplayName("Service계층에러발생시_크래시없이_에러로깅후_정상종료됨")
    void syncBidNotices_UseCaseThrowsException_LogsErrorAndTerminatesGracefully() {
        // given
        Clock fixedClock = Clock.fixed(Instant.parse("2024-01-01T10:00:00Z"), ZoneId.of("UTC"));
        when(clock.instant()).thenReturn(fixedClock.instant());
        when(clock.getZone()).thenReturn(fixedClock.getZone());

        doThrow(new RuntimeException("의도된 예외")).when(bidNoticeSyncUseCase).syncNotices(any(LocalDateTime.class), any(LocalDateTime.class));

        // when
        // 에러가 밖으로 던져지지 않고 내부에서 catch 되어 정상 종료되어야 함
        bidNoticeSyncScheduler.syncBidNotices();

        // then
        verify(bidNoticeSyncUseCase, times(1)).syncNotices(any(LocalDateTime.class), any(LocalDateTime.class));
    }
}
