package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.OffsetDateTime

class BidNoticeResultContentFingerprintTest {
    private val fingerprint = BidNoticeResultContentFingerprint()

    @Test
    @DisplayName("동일 숫자의 BigDecimal scale 차이는 같은 fingerprint를 만든다")
    fun create_equivalentDecimalScale_returnsSameFingerprint() {
        assertThat(fingerprint.create(listOf(BigDecimal("1.0"))))
            .isEqualTo(fingerprint.create(listOf(BigDecimal("1.000"))))
    }

    @Test
    @DisplayName("동일 instant의 다른 offset은 같은 fingerprint를 만든다")
    fun create_sameInstantDifferentOffset_returnsSameFingerprint() {
        val first = OffsetDateTime.parse("2026-08-12T09:00:00+09:00")
        val second = OffsetDateTime.parse("2026-08-12T00:00:00Z")

        assertThat(fingerprint.create(listOf(first))).isEqualTo(fingerprint.create(listOf(second)))
    }

    @Test
    @DisplayName("null, 문자열, 숫자와 중첩 목록의 타입 경계는 서로 다른 fingerprint를 만든다")
    fun create_differentTypesAndBoundaries_returnsDifferentFingerprints() {
        val values =
            listOf(
                fingerprint.create(listOf(null)),
                fingerprint.create(listOf("")),
                fingerprint.create(listOf("1")),
                fingerprint.create(listOf(1)),
                fingerprint.create(listOf(1L)),
                fingerprint.create(listOf(listOf("1"))),
            )

        assertThat(values.distinct()).hasSize(values.size)
        assertThat(values).allMatch { it.matches(Regex("[0-9a-f]{64}")) }
    }

    @Test
    @DisplayName("enum의 타입과 이름을 canonical 값에 포함한다")
    fun create_enumValue_isStableAndDistinct() {
        val first = fingerprint.create(listOf(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK))
        val second = fingerprint.create(listOf(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_SERVC))

        assertThat(first).isNotEqualTo(second)
    }

    @Test
    @DisplayName("지원하지 않는 타입은 조용히 문자열화하지 않고 실패한다")
    fun create_unsupportedType_throwsIllegalStateException() {
        assertThrows<IllegalStateException> { fingerprint.create(listOf(1.5)) }
    }
}
