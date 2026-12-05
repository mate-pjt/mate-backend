package kr.co.mate.mate_api.application.service.bid.correctionround

import kr.co.mate.mate_api.application.port.out.bid.correctionround.BidNoticeCorrectionRoundReadModel
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class BidNoticeCorrectionRoundOrderTest {
    @Test
    @DisplayName("모든 차수가 숫자면 자릿수가 달라도 숫자 크기로 최신 차수부터 정렬한다")
    fun newestFirst_allDigits_comparesNumerically() {
        val sorted = BidNoticeCorrectionRoundOrder.newestFirst(rounds("9", "010", "000", "001"))

        assertThat(sorted.map { it.bidNtceOrd }).containsExactly("010", "9", "001", "000")
    }

    @Test
    @DisplayName("숫자가 아닌 차수가 섞이면 문자열로 비교한다")
    fun newestFirst_nonDigit_comparesAsString() {
        val sorted = BidNoticeCorrectionRoundOrder.newestFirst(rounds("9", "010", "A01"))

        assertThat(sorted.map { it.bidNtceOrd }).containsExactly("A01", "9", "010")
    }

    private fun rounds(vararg ords: String) =
        ords.mapIndexed { index, ord ->
            BidNoticeCorrectionRoundReadModel(index + 1L, "R26BK00000285", ord, null, null, null)
        }
}
