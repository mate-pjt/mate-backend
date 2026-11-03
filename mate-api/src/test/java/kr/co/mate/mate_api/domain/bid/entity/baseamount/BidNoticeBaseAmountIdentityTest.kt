package kr.co.mate.mate_api.domain.bid.entity.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class BidNoticeBaseAmountIdentityTest {
    @Test
    @DisplayName("NOTICE identity는 분류번호 없이 생성된다")
    fun notice_hasNoClassificationNumber() {
        val identity = BidNoticeBaseAmountIdentity.notice()

        assertThat(identity.scope).isEqualTo(BidNoticeBaseAmountScope.NOTICE)
        assertThat(identity.bidClassificationNo).isNull()
    }

    @ParameterizedTest
    @ValueSource(strings = ["0", "1", "99999999999999999999"])
    @DisplayName("CLASSIFICATION identity는 20자리 이하의 0 또는 양의 decimal 문자열을 보존한다")
    fun classification_validPositiveDecimal_preserved(value: String) {
        val identity = BidNoticeBaseAmountIdentity.classification(value)

        assertThat(identity.scope).isEqualTo(BidNoticeBaseAmountScope.CLASSIFICATION)
        assertThat(identity.bidClassificationNo).isEqualTo(value)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "00", "01", "-1", "1.0", "A", "100000000000000000000"])
    @DisplayName("CLASSIFICATION identity는 정규화되지 않은 분류번호를 C006으로 거부한다")
    fun classification_invalidValue_throwsInternalInvariantError(value: String) {
        assertThatThrownBy { BidNoticeBaseAmountIdentity.classification(value) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }
}
