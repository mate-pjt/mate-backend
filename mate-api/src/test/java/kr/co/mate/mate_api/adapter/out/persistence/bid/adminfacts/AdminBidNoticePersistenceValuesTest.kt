package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class AdminBidNoticePersistenceValuesTest {
    @Test
    @DisplayName("관리자 facts의 필수 DB 값이 없으면 내부 정합성 오류로 분류한다")
    fun requiredAdminFact_null_throwsConsistencyError() {
        assertThatThrownBy { requiredAdminFact<Long>(null, "공고 ID가 없습니다.") }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                assertThat(exception.message).contains("공고 ID가 없습니다.")
            }
    }

    @Test
    @DisplayName("관리자 facts의 알 수 없는 enum 값은 내부 정합성 오류로 분류한다")
    fun adminFactEnum_unknownValue_throwsConsistencyError() {
        assertThatThrownBy { adminFactEnum<BidType>("UNKNOWN_BID_TYPE") }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                assertThat(exception.message).contains("type=BidType", "value=UNKNOWN_BID_TYPE")
            }
    }
}
