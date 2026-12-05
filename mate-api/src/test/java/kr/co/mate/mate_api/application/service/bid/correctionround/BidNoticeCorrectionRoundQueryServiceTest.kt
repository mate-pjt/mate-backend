package kr.co.mate.mate_api.application.service.bid.correctionround

import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundQuery
import kr.co.mate.mate_api.application.port.out.bid.correctionround.BidNoticeCorrectionRoundQueryPort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import java.time.Clock

class BidNoticeCorrectionRoundQueryServiceTest {
    @Test
    @DisplayName("공고 ID가 0 이하이면 공개 확인과 차수 조회 없이 입력 오류를 낸다")
    fun get_nonPositiveId_throwsInvalidInput() {
        val queryPort = mock(BidNoticeCorrectionRoundQueryPort::class.java)
        val publicationGuard = mock(BidNoticeUserPublicationGuard::class.java)
        val service = BidNoticeCorrectionRoundQueryService(queryPort, publicationGuard, Clock.systemUTC())

        listOf(0L, -1L).forEach { bidNoticeId ->
            assertThatThrownBy { service.get(BidNoticeCorrectionRoundQuery(bidNoticeId)) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
        verifyNoInteractions(queryPort, publicationGuard)
    }
}
