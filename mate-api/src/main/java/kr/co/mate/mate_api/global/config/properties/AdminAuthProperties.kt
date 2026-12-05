package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 관리자 세션 설정을 바인딩한다.
 *
 * @property sessionValidity 로그인 시각부터 관리자 세션을 쓸 수 있는 절대 기간. 요청이 와도 늘어나지 않는다.
 */
@ConfigurationProperties(prefix = "mate.auth.admin")
class AdminAuthProperties(
    val sessionValidity: Duration = Duration.ofHours(12),
) {
    init {
        require(sessionValidity in Duration.ofHours(1)..Duration.ofHours(24)) { "관리자 세션 수명은 1시간 이상 24시간 이하여야 합니다." }
    }
}
