package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class BidNoticePersistenceFactsTest {
    @Test
    fun `필수 persistence fact와 저장 enum은 유효한 값을 그대로 반환한다`() {
        assertThat(requiredPersistenceFact(7L, "missing")).isEqualTo(7L)
        assertThat(persistenceFactEnum<BidType>("GOODS")).isEqualTo(BidType.GOODS)
    }

    @Test
    fun `필수 fact 누락과 알 수 없는 enum은 C006으로 거부한다`() {
        assertThatThrownBy { requiredPersistenceFact(null as Long?, "missing") }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
        assertThatThrownBy { persistenceFactEnum<BidType>("UNKNOWN_TYPE") }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }
}
