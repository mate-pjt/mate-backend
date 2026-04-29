package kr.co.mate.mate_api.domain.bid.service;

import kr.co.mate.mate_api.domain.bid.entity.BidNotice;
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeBulkRepository;
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeRepository;
import kr.co.mate.mate_api.global.client.nara.NaraMarketClient;
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidNoticeDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BidNoticeSyncServiceTest {

    @Mock
    private NaraMarketClient naraMarketClient;

    @Mock
    private BidNoticeRepository bidNoticeRepository;

    @Mock
    private BidNoticeBulkRepository bidNoticeBulkRepository;

    @Mock
    private TransactionTemplate transactionTemplate;

    @InjectMocks
    private BidNoticeSyncService bidNoticeSyncService;

    /**
     * TransactionTemplate.execute()를 Mock으로 처리할 때,
     * 전달된 콜백을 실제로 실행하도록 설정합니다.
     */
    private void setupTransactionTemplate() {
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(null);
        });
    }

    @Test
    @DisplayName("신규_공고수집_정상적으로_BulkInsert됨")
    void syncNotices_NewNotices_BulkInsertsProperly() {
        // given
        setupTransactionTemplate();
        LocalDateTime from = LocalDateTime.now().minusMinutes(30);
        LocalDateTime to = LocalDateTime.now();

        NaraBidNoticeDto mockDto1 = new NaraBidNoticeDto("202401", "00", "공고1", "일반", "일반", "일반", 
                "2024-01-01 10:00:00", "2024-01-02 10:00:00", "2024-01-02 11:00:00", 
                "기관1", "수요1", 1000L, 1000L, "100.0", "Y", "N", "N", "N", "N", "N", "N", "1", "url", "file");
        
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
                .thenReturn(List.of(mockDto1));
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(2)))
                .thenReturn(List.of());

        when(bidNoticeRepository.findByBidNtceNoIn(anyList())).thenReturn(List.of());

        // when
        bidNoticeSyncService.syncNotices(from, to);

        // then
        verify(bidNoticeBulkRepository, times(1)).bulkInsert(anyList());
    }

    @Test
    @DisplayName("기존_공고수집_정상적으로_DirtyChecking으로_Update됨")
    void syncNotices_ExistingNotices_UpdatesProperly() {
        // given
        setupTransactionTemplate();
        LocalDateTime from = LocalDateTime.now().minusMinutes(30);
        LocalDateTime to = LocalDateTime.now();

        NaraBidNoticeDto mockDto1 = new NaraBidNoticeDto("202401", "01", "업데이트공고", "일반", "일반", "일반", 
                "2024-01-01 10:00:00", "2024-01-02 10:00:00", "2024-01-02 11:00:00", 
                "기관1", "수요1", 1000L, 1000L, "100.0", "Y", "N", "N", "N", "N", "N", "N", "1", "url", "file");
        
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
                .thenReturn(List.of(mockDto1));
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(2)))
                .thenReturn(List.of());

        BidNotice existingNotice = BidNotice.builder()
                .bidNtceNo("202401")
                .noticeName("구 공고명")
                .build();
        when(bidNoticeRepository.findByBidNtceNoIn(anyList())).thenReturn(List.of(existingNotice));

        // when
        bidNoticeSyncService.syncNotices(from, to);

        // then
        org.junit.jupiter.api.Assertions.assertEquals("업데이트공고", existingNotice.getNoticeName());
        verify(bidNoticeBulkRepository, never()).bulkInsert(anyList());
    }

    @Test
    @DisplayName("페이지네이션_순회_여러페이지를_정상조회함")
    void syncNotices_MultiplePages_IteratesCorrectly() {
        // given
        setupTransactionTemplate();
        LocalDateTime from = LocalDateTime.now().minusMinutes(30);
        LocalDateTime to = LocalDateTime.now();

        NaraBidNoticeDto dtoPage1 = new NaraBidNoticeDto("P1", "00", "공고1", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        NaraBidNoticeDto dtoPage2 = new NaraBidNoticeDto("P2", "00", "공고2", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
                .thenReturn(List.of(dtoPage1));
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(2)))
                .thenReturn(List.of(dtoPage2));
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(3)))
                .thenReturn(List.of());

        when(bidNoticeRepository.findByBidNtceNoIn(anyList())).thenReturn(List.of());

        // when
        bidNoticeSyncService.syncNotices(from, to);

        // then
        verify(naraMarketClient, times(3)).getBidNotices(anyString(), anyString(), anyString(), anyInt());
        verify(bidNoticeBulkRepository, times(2)).bulkInsert(anyList());
    }

    @Test
    @DisplayName("빈응답반환시_에러없이_정상종료됨")
    void syncNotices_EmptyResponse_TerminatesGracefully() {
        // given
        LocalDateTime from = LocalDateTime.now().minusMinutes(30);
        LocalDateTime to = LocalDateTime.now();

        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
                .thenReturn(List.of());

        // when
        bidNoticeSyncService.syncNotices(from, to);

        // then
        verify(naraMarketClient, times(1)).getBidNotices(anyString(), anyString(), anyString(), anyInt());
        verify(bidNoticeBulkRepository, never()).bulkInsert(anyList());
    }

    @Test
    @DisplayName("비정상날짜형식반환시_파싱에러발생하지않고_Null저장됨")
    void syncNotices_InvalidDate_ParsesAsNull() {
        // given
        setupTransactionTemplate();
        LocalDateTime from = LocalDateTime.now().minusMinutes(30);
        LocalDateTime to = LocalDateTime.now();

        NaraBidNoticeDto mockDto1 = new NaraBidNoticeDto("202401", "00", "공고1", "일반", "일반", "일반", 
                "잘못된날짜형식", null, null,
                "기관1", "수요1", 1000L, 1000L, "100.0", "Y", "N", "N", "N", "N", "N", "N", "1", "url", "file");
        
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
                .thenReturn(List.of(mockDto1));
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(2)))
                .thenReturn(List.of());

        when(bidNoticeRepository.findByBidNtceNoIn(anyList())).thenReturn(List.of());

        // when
        bidNoticeSyncService.syncNotices(from, to);

        // then
        verify(bidNoticeBulkRepository, times(1)).bulkInsert(argThat(notices -> {
            BidNotice notice = notices.get(0);
            return notice.getBidBeginDate() == null &&
                   notice.getBidEndDate() == null &&
                   notice.getOpenDate() == null;
        }));
    }

    @Test
    @DisplayName("주요필드Null반환시_기본값으로_안전하게처리됨")
    void syncNotices_NullFields_UsesDefaults() {
        // given
        setupTransactionTemplate();
        LocalDateTime from = LocalDateTime.now().minusMinutes(30);
        LocalDateTime to = LocalDateTime.now();

        NaraBidNoticeDto mockDto1 = new NaraBidNoticeDto("202401", "00", "공고1", null, null, null, 
                null, null, null, 
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
                .thenReturn(List.of(mockDto1));
        when(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(2)))
                .thenReturn(List.of());

        when(bidNoticeRepository.findByBidNtceNoIn(anyList())).thenReturn(List.of());

        // when
        bidNoticeSyncService.syncNotices(from, to);

        // then
        verify(bidNoticeBulkRepository, times(1)).bulkInsert(argThat(notices -> {
            BidNotice notice = notices.get(0);
            return notice.getBudgetAmount().getAmount().intValue() == 0 &&
                   notice.getEstimatedPrice().getAmount().intValue() == 0 &&
                   !notice.isLocalRestricted() &&
                   !notice.isPqRequired();
        }));
    }
}
