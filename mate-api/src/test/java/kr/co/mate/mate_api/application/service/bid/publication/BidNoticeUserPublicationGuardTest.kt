package kr.co.mate.mate_api.application.service.bid.publication

import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows

class BidNoticeUserPublicationGuardTest {
    @Test
    @DisplayName("활성 publication이 있으면 사용자 조회를 허용한다")
    fun requirePublished_published_returnsNormally() {
        val guard = BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { true })

        assertDoesNotThrow { guard.requirePublished(17L) }
    }

    @Test
    @DisplayName("미존재·삭제·미공개를 구분하지 않는 C003 경계를 제공한다")
    fun requirePublished_notPublished_throwsResourceNotFoundWithoutReadinessDetails() {
        val guard = BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { false })

        val exception = assertThrows<MateException> { guard.requirePublished(17L) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
        assertThat(exception.message).isEqualTo("입찰공고를 찾을 수 없습니다. id=17")
        assertThat(exception.message).doesNotContain("publication", "readiness", "미공개", "삭제")
    }
}
