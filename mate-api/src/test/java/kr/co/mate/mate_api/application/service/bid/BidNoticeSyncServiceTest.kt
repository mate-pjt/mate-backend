package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeUpsertResult
import kr.co.mate.mate_api.application.port.out.nara.NaraBidNotice
import kr.co.mate.mate_api.application.port.out.nara.NaraMarketPort
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mock
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.eq
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import java.time.LocalDateTime

@ExtendWith(MockitoExtension::class)
class BidNoticeSyncServiceTest {
    @Mock
    private lateinit var naraMarketPort: NaraMarketPort

    @Mock
    private lateinit var bidNoticePersistencePort: BidNoticePersistencePort

    private lateinit var bidNoticeSyncService: BidNoticeSyncService

    @BeforeEach
    fun setUp() {
        bidNoticeSyncService =
            BidNoticeSyncService(
                naraMarketPort = naraMarketPort,
                bidNoticePersistencePort = bidNoticePersistencePort,
            )
    }

    @Test
    @DisplayName("신규 공고 수집 시 upsert port를 호출한다")
    fun syncNotices_newNotices_callsUpsertPort() {
        val dto = bidNoticeDto(bidNtceNo = "202401", bidNtceOrd = "00", bidNtceNm = "공고1")

        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(1))).thenReturn(listOf(dto))
        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(2))).thenReturn(emptyList())
        `when`(bidNoticePersistencePort.upsertAll(anyList())).thenReturn(BidNoticeUpsertResult(insertedCount = 1, updatedCount = 0))

        bidNoticeSyncService.syncNotices(FROM, TO)

        verify(naraMarketPort).getBidNotices("1", "202606220900", "202606221000", 1)
        verify(bidNoticePersistencePort, times(1)).upsertAll(anyList())
    }

    @Test
    @DisplayName("페이지가 여러 개면 각 페이지마다 upsert를 호출한다")
    fun syncNotices_multiplePages_callsUpsertPerPage() {
        val page1 = bidNoticeDto(bidNtceNo = "P1", bidNtceOrd = "00", bidNtceNm = "공고1")
        val page2 = bidNoticeDto(bidNtceNo = "P2", bidNtceOrd = "00", bidNtceNm = "공고2")

        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(1))).thenReturn(listOf(page1))
        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(2))).thenReturn(listOf(page2))
        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(3))).thenReturn(emptyList())
        `when`(bidNoticePersistencePort.upsertAll(anyList()))
            .thenReturn(
                BidNoticeUpsertResult(insertedCount = 1, updatedCount = 0),
                BidNoticeUpsertResult(insertedCount = 0, updatedCount = 1),
            )

        bidNoticeSyncService.syncNotices(FROM, TO)

        verify(naraMarketPort, times(3)).getBidNotices(anyString(), anyString(), anyString(), anyInt())
        verify(bidNoticePersistencePort, times(2)).upsertAll(anyList())
    }

    @Test
    @DisplayName("빈 응답이면 upsert를 호출하지 않고 종료한다")
    fun syncNotices_emptyResponse_terminatesGracefully() {
        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(1))).thenReturn(emptyList())

        bidNoticeSyncService.syncNotices(FROM, TO)

        verify(naraMarketPort, times(1)).getBidNotices(anyString(), anyString(), anyString(), anyInt())
        verify(bidNoticePersistencePort, never()).upsertAll(anyList())
    }

    @Test
    @DisplayName("비정상 날짜 형식은 null로 변환해 upsert command에 담는다")
    fun syncNotices_invalidDate_mapsDateFieldsToNull() {
        val dto =
            bidNoticeDto(
                bidNtceNo = "202401",
                bidNtceOrd = "00",
                bidNtceNm = "공고1",
                bidBeginDt = "잘못된날짜형식",
                bidClseDt = "2026-06-23 18:00:00",
                opengDt = "2026-06-24 10:30:00",
            )
        var capturedCommands: List<BidNoticeUpsertCommand>? = null

        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(1))).thenReturn(listOf(dto))
        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(2))).thenReturn(emptyList())
        doAnswer { invocation ->
            capturedCommands = invocation.getArgument(0)
            BidNoticeUpsertResult(insertedCount = 1, updatedCount = 0)
        }.`when`(bidNoticePersistencePort).upsertAll(anyList())

        bidNoticeSyncService.syncNotices(FROM, TO)

        val command = requireNotNull(capturedCommands).single()
        assertThat(command.bidBeginDate).isNull()
        assertThat(command.bidEndDate).isEqualTo(LocalDateTime.of(2026, 6, 23, 18, 0))
        assertThat(command.openDate).isEqualTo(LocalDateTime.of(2026, 6, 24, 10, 30))
    }

    @Test
    @DisplayName("주요 필드가 null이면 기본값으로 변환해 upsert command에 담는다")
    fun syncNotices_nullFields_usesDefaults() {
        val dto = bidNoticeDto(bidNtceNo = "202401", bidNtceOrd = "00", bidNtceNm = "공고1")
        var capturedCommands: List<BidNoticeUpsertCommand>? = null

        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(1))).thenReturn(listOf(dto))
        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(2))).thenReturn(emptyList())
        doAnswer { invocation ->
            capturedCommands = invocation.getArgument(0)
            BidNoticeUpsertResult(insertedCount = 1, updatedCount = 0)
        }.`when`(bidNoticePersistencePort).upsertAll(anyList())

        bidNoticeSyncService.syncNotices(FROM, TO)

        val command = requireNotNull(capturedCommands).single()
        assertThat(command.budgetAmount?.longValue()).isEqualTo(0L)
        assertThat(command.estimatedPrice?.longValue()).isEqualTo(0L)
        assertThat(command.isLocalRestricted).isFalse()
        assertThat(command.isPqRequired).isFalse()
    }

    @Test
    @DisplayName("나라장터 DTO의 저장 대상 필드를 upsert command로 변환한다")
    fun syncNotices_completeDto_mapsAllPersistedFields() {
        val dto =
            bidNoticeDto(
                bidNtceNo = "20260622-001",
                bidNtceOrd = "03",
                bidNtceNm = "전체 필드 공고",
                bidMethdNm = "전자입찰",
                bidBeginDt = "2026-06-22 09:00:00",
                bidClseDt = "2026-06-23 18:00:00",
                opengDt = "2026-06-24 10:30:00",
                ntceInsttNm = "공고기관",
                dminsttNm = "수요기관",
                asignBdgtAmt = 100_000L,
                presmptPrce = 90_000L,
                bidPrtcptLmtYn = "Y",
                rgnDutyJntcontrctYn = "Y",
                pqEvalYn = "Y",
                dtlsBidYn = "Y",
            )
        var capturedCommands: List<BidNoticeUpsertCommand>? = null
        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(1))).thenReturn(listOf(dto))
        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(2))).thenReturn(emptyList())
        doAnswer { invocation ->
            capturedCommands = invocation.getArgument(0)
            BidNoticeUpsertResult(insertedCount = 1, updatedCount = 0)
        }.`when`(bidNoticePersistencePort).upsertAll(anyList())

        bidNoticeSyncService.syncNotices(FROM, TO)

        val command = requireNotNull(capturedCommands).single()
        assertThat(command.bidNtceNo).isEqualTo("20260622-001")
        assertThat(command.bidNtceOrd).isEqualTo("03")
        assertThat(command.noticeName).isEqualTo("전체 필드 공고")
        assertThat(command.bidBeginDate).isEqualTo(LocalDateTime.of(2026, 6, 22, 9, 0))
        assertThat(command.bidEndDate).isEqualTo(LocalDateTime.of(2026, 6, 23, 18, 0))
        assertThat(command.openDate).isEqualTo(LocalDateTime.of(2026, 6, 24, 10, 30))
        assertThat(command.orderAgencyName).isEqualTo("공고기관")
        assertThat(command.demandAgencyName).isEqualTo("수요기관")
        assertThat(command.orderingRegionName).isEqualTo("기타(API 추가조회 필요)")
        assertThat(command.budgetAmount?.longValue()).isEqualTo(100_000L)
        assertThat(command.estimatedPrice?.longValue()).isEqualTo(90_000L)
        assertThat(command.isLocalRestricted).isTrue()
        assertThat(command.isJointVentureMandatory).isTrue()
        assertThat(command.isPqRequired).isTrue()
        assertThat(command.isDetailedBid).isTrue()
        assertThat(command.bidMethod).isEqualTo("전자입찰")
    }

    @Test
    @DisplayName("repository 저장이 실패하면 예외를 전파하고 다음 페이지를 요청하지 않는다")
    fun syncNotices_repositoryFailure_propagatesAndStopsPagination() {
        val dto = bidNoticeDto(bidNtceNo = "FAIL-001", bidNtceOrd = "00", bidNtceNm = "실패 공고")
        val failure = IllegalStateException("repository failure")
        `when`(naraMarketPort.getBidNotices(anyString(), anyString(), anyString(), eq(1))).thenReturn(listOf(dto))
        `when`(bidNoticePersistencePort.upsertAll(anyList())).thenThrow(failure)

        assertThatThrownBy { bidNoticeSyncService.syncNotices(FROM, TO) }.isSameAs(failure)

        verify(naraMarketPort, never()).getBidNotices(anyString(), anyString(), anyString(), eq(2))
    }

    private fun bidNoticeDto(
        bidNtceNo: String,
        bidNtceOrd: String,
        bidNtceNm: String,
        bidMethdNm: String? = null,
        bidBeginDt: String? = null,
        bidClseDt: String? = null,
        opengDt: String? = null,
        ntceInsttNm: String? = null,
        dminsttNm: String? = null,
        asignBdgtAmt: Long? = null,
        presmptPrce: Long? = null,
        bidPrtcptLmtYn: String? = null,
        rgnDutyJntcontrctYn: String? = null,
        pqEvalYn: String? = null,
        dtlsBidYn: String? = null,
    ): NaraBidNotice =
        NaraBidNotice(
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            bidNtceNm = bidNtceNm,
            ntceKindNm = null,
            bidMethdNm = bidMethdNm,
            cntrctCnclsMthdNm = null,
            bidBeginDt = bidBeginDt,
            bidClseDt = bidClseDt,
            opengDt = opengDt,
            ntceInsttNm = ntceInsttNm,
            dminsttNm = dminsttNm,
            asignBdgtAmt = asignBdgtAmt,
            presmptPrce = presmptPrce,
            sucsfbidLwltRate = null,
            bidPrtcptLmtYn = bidPrtcptLmtYn,
            ntceDscrptYn = null,
            rgnDutyJntcontrctYn = rgnDutyJntcontrctYn,
            pqEvalYn = pqEvalYn,
            arsltCmptYn = null,
            mtltyAdvcPsblYn = null,
            dtlsBidYn = dtlsBidYn,
            cmmnSpldmdMethdCd = null,
            ntceSpecDocUrl1 = null,
            ntceSpecFileNm1 = null,
        )

    companion object {
        private val FROM: LocalDateTime = LocalDateTime.of(2026, 6, 22, 9, 0)
        private val TO: LocalDateTime = LocalDateTime.of(2026, 6, 22, 10, 0)
    }
}
