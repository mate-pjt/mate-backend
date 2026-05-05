package kr.co.mate.mate_api.domain.bid.service

import kr.co.mate.mate_api.domain.bid.entity.BidNotice
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeBulkRepository
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeRepository
import kr.co.mate.mate_api.global.client.nara.NaraMarketClient
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidNoticeDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyString
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.Mockito.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime

@ExtendWith(MockitoExtension::class)
class BidNoticeSyncServiceTest {
    @Mock
    private lateinit var naraMarketClient: NaraMarketClient

    @Mock
    private lateinit var bidNoticeRepository: BidNoticeRepository

    @Mock
    private lateinit var bidNoticeBulkRepository: BidNoticeBulkRepository

    @Mock
    private lateinit var transactionTemplate: TransactionTemplate

    @InjectMocks
    private lateinit var bidNoticeSyncService: BidNoticeSyncService

    private fun setupTransactionTemplate() {
        val mockStatus = mock(TransactionStatus::class.java)
        `when`(transactionTemplate.execute(any(TransactionCallback::class.java))).thenAnswer { invocation ->
            val callback = invocation.getArgument<TransactionCallback<*>>(0)
            callback.doInTransaction(mockStatus)
        }
    }

    @Test
    @DisplayName("신규_공고수집_정상적으로_BulkInsert됨")
    fun syncNotices_NewNotices_BulkInsertsProperly() {
        // given
        setupTransactionTemplate()
        val from = LocalDateTime.now().minusMinutes(30)
        val to = LocalDateTime.now()

        val mockDto1 =
            NaraBidNoticeDto(
                "202401",
                "00",
                "공고1",
                "일반",
                "일반",
                "일반",
                "2024-01-01 10:00:00",
                "2024-01-02 10:00:00",
                "2024-01-02 11:00:00",
                "기관1",
                "수요1",
                1000L,
                1000L,
                "100.0",
                "Y",
                "N",
                "N",
                "N",
                "N",
                "N",
                "N",
                "1",
                "url",
                "file",
            )

        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
            .thenReturn(listOf(mockDto1))
        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(2)))
            .thenReturn(emptyList())

        `when`(bidNoticeRepository.findByBidNtceNoInAndBidNtceOrdIn(anyList(), anyList())).thenReturn(emptyList())

        // when
        bidNoticeSyncService.syncNotices(from, to)

        // then
        verify(bidNoticeBulkRepository, times(1)).bulkInsert(anyList())
    }

    @Test
    @DisplayName("기존_공고수집_정상적으로_DirtyChecking으로_Update됨")
    fun syncNotices_ExistingNotices_UpdatesProperly() {
        // given
        setupTransactionTemplate()
        val from = LocalDateTime.now().minusMinutes(30)
        val to = LocalDateTime.now()

        val mockDto1 =
            NaraBidNoticeDto(
                "202401",
                "01",
                "업데이트공고",
                "일반",
                "일반",
                "일반",
                "2024-01-01 10:00:00",
                "2024-01-02 10:00:00",
                "2024-01-02 11:00:00",
                "기관1",
                "수요1",
                1000L,
                1000L,
                "100.0",
                "Y",
                "N",
                "N",
                "N",
                "N",
                "N",
                "N",
                "1",
                "url",
                "file",
            )

        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
            .thenReturn(listOf(mockDto1))
        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(2)))
            .thenReturn(emptyList())

        val existingNotice =
            BidNotice(
                bidNtceNo = "202401",
                bidNtceOrd = "01",
                noticeName = "구 공고명",
            )
        `when`(bidNoticeRepository.findByBidNtceNoInAndBidNtceOrdIn(anyList(), anyList())).thenReturn(listOf(existingNotice))

        // when
        bidNoticeSyncService.syncNotices(from, to)

        // then
        assertEquals("업데이트공고", existingNotice.noticeName)
        verify(bidNoticeBulkRepository, never()).bulkInsert(anyList())
    }

    @Test
    @DisplayName("페이지네이션_순회_여러페이지를_정상조회함")
    fun syncNotices_MultiplePages_IteratesCorrectly() {
        // given
        setupTransactionTemplate()
        val from = LocalDateTime.now().minusMinutes(30)
        val to = LocalDateTime.now()

        val dtoPage1 =
            NaraBidNoticeDto(
                "P1",
                "00",
                "공고1",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
            )
        val dtoPage2 =
            NaraBidNoticeDto(
                "P2",
                "00",
                "공고2",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
            )

        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
            .thenReturn(listOf(dtoPage1))
        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(2)))
            .thenReturn(listOf(dtoPage2))
        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(3)))
            .thenReturn(emptyList())

        `when`(bidNoticeRepository.findByBidNtceNoInAndBidNtceOrdIn(anyList(), anyList())).thenReturn(emptyList())

        // when
        bidNoticeSyncService.syncNotices(from, to)

        // then
        verify(naraMarketClient, times(3)).getBidNotices(anyString(), anyString(), anyString(), anyInt())
        verify(bidNoticeBulkRepository, times(2)).bulkInsert(anyList())
    }

    @Test
    @DisplayName("빈응답반환시_에러없이_정상종료됨")
    fun syncNotices_EmptyResponse_TerminatesGracefully() {
        // given
        val from = LocalDateTime.now().minusMinutes(30)
        val to = LocalDateTime.now()

        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
            .thenReturn(emptyList())

        // when
        bidNoticeSyncService.syncNotices(from, to)

        // then
        verify(naraMarketClient, times(1)).getBidNotices(anyString(), anyString(), anyString(), anyInt())
        verify(bidNoticeBulkRepository, never()).bulkInsert(anyList())
    }

    @Test
    @DisplayName("비정상날짜형식반환시_파싱에러발생하지않고_Null저장됨")
    fun syncNotices_InvalidDate_ParsesAsNull() {
        // given
        setupTransactionTemplate()
        val from = LocalDateTime.now().minusMinutes(30)
        val to = LocalDateTime.now()

        val mockDto1 =
            NaraBidNoticeDto(
                "202401",
                "00",
                "공고1",
                "일반",
                "일반",
                "일반",
                "잘못된날짜형식",
                null,
                null,
                "기관1",
                "수요1",
                1000L,
                1000L,
                "100.0",
                "Y",
                "N",
                "N",
                "N",
                "N",
                "N",
                "N",
                "1",
                "url",
                "file",
            )

        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
            .thenReturn(listOf(mockDto1))
        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(2)))
            .thenReturn(emptyList())

        `when`(bidNoticeRepository.findByBidNtceNoInAndBidNtceOrdIn(anyList(), anyList())).thenReturn(emptyList())

        var capturedNotices: List<BidNotice>? = null
        doAnswer { invocation ->
            capturedNotices = invocation.getArgument(0)
            null
        }.`when`(bidNoticeBulkRepository).bulkInsert(anyList())

        // when
        bidNoticeSyncService.syncNotices(from, to)

        // then
        assertEquals(1, capturedNotices?.size)
        val notice = capturedNotices!![0]
        assertEquals(null, notice.bidBeginDate)
        assertEquals(null, notice.bidEndDate)
        assertEquals(null, notice.openDate)
    }

    @Test
    @DisplayName("주요필드Null반환시_기본값으로_안전하게처리됨")
    fun syncNotices_NullFields_UsesDefaults() {
        // given
        setupTransactionTemplate()
        val from = LocalDateTime.now().minusMinutes(30)
        val to = LocalDateTime.now()

        val mockDto1 =
            NaraBidNoticeDto(
                "202401",
                "00",
                "공고1",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
            )

        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(1)))
            .thenReturn(listOf(mockDto1))
        `when`(naraMarketClient.getBidNotices(anyString(), anyString(), anyString(), eq(2)))
            .thenReturn(emptyList())

        `when`(bidNoticeRepository.findByBidNtceNoInAndBidNtceOrdIn(anyList(), anyList())).thenReturn(emptyList())

        var capturedNotices: List<BidNotice>? = null
        doAnswer { invocation ->
            capturedNotices = invocation.getArgument(0)
            null
        }.`when`(bidNoticeBulkRepository).bulkInsert(anyList())

        // when
        bidNoticeSyncService.syncNotices(from, to)

        // then
        assertEquals(1, capturedNotices?.size)
        val notice = capturedNotices!![0]
        assertEquals(0, notice.budgetAmount?.amount?.toInt())
        assertEquals(0, notice.estimatedPrice?.amount?.toInt())
        assertEquals(false, notice.isLocalRestricted)
        assertEquals(false, notice.isPqRequired)
    }
}
