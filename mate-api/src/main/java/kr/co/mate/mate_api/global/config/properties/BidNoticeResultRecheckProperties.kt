package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** 개찰·낙찰 결과 재확인의 고정 slot과 자동 확인 기한을 관리한다. */
@ConfigurationProperties(prefix = "mate.bid-result.recheck")
data class BidNoticeResultRecheckProperties(
    val openingInitialDelay: Duration = Duration.ofMinutes(10),
    val openingFastUntil: Duration = Duration.ofHours(2),
    val openingFastInterval: Duration = Duration.ofMinutes(10),
    val openingHourlyUntil: Duration = Duration.ofDays(3),
    val openingHourlyInterval: Duration = Duration.ofHours(1),
    val openingSixHourlyUntil: Duration = Duration.ofDays(7),
    val openingSixHourlyInterval: Duration = Duration.ofHours(6),
    val openingDailyUntil: Duration = Duration.ofDays(30),
    val openingDailyInterval: Duration = Duration.ofDays(1),
    val awardInitialDelay: Duration = Duration.ofDays(1),
    val awardInterval: Duration = Duration.ofDays(1),
    val awardExhaustAfter: Duration = Duration.ofDays(90),
) {
    init {
        val durations =
            listOf(
                openingInitialDelay,
                openingFastUntil,
                openingFastInterval,
                openingHourlyUntil,
                openingHourlyInterval,
                openingSixHourlyUntil,
                openingSixHourlyInterval,
                openingDailyUntil,
                openingDailyInterval,
                awardInitialDelay,
                awardInterval,
                awardExhaustAfter,
            )
        require(durations.all { !it.isZero && !it.isNegative }) { "BID_RESULT recheck 설정은 모두 양수여야 합니다." }
        require(openingInitialDelay <= openingFastUntil) { "최초 개찰 확인 지연은 빠른 확인 구간 이하여야 합니다." }
        require(openingFastUntil < openingHourlyUntil) { "개찰 재확인 구간 순서가 올바르지 않습니다." }
        require(openingHourlyUntil < openingSixHourlyUntil) { "개찰 재확인 구간 순서가 올바르지 않습니다." }
        require(openingSixHourlyUntil < openingDailyUntil) { "개찰 재확인 구간 순서가 올바르지 않습니다." }
        require(awardInitialDelay <= awardExhaustAfter) { "최종 낙찰 재확인 구간 순서가 올바르지 않습니다." }
    }
}
