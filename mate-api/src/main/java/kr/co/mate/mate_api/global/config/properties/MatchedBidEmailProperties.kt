package kr.co.mate.mate_api.global.config.properties

import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailProcessLimits
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import org.springframework.boot.context.properties.ConfigurationProperties

/** 자동 실행 설정이다. 비활성 환경에는 새 주소 설정을 요구하지 않지만 활성화할 때는 제출 가능한 값이어야 한다. */
@ConfigurationProperties(prefix = "mate.matched-bid-email")
class MatchedBidEmailProperties(
    val schedulerEnabled: Boolean = false,
    val origin: String = "",
    val from: String = "",
    val limits: MatchedBidEmailProcessLimits = MatchedBidEmailProcessLimits(),
) {
    init {
        if (schedulerEnabled) {
            MatchedBidEmailOrigin(origin)
            Email.of(from)
        }
    }
}
