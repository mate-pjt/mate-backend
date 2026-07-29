package kr.co.mate.mate_api.application.service.bid

import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/** 나라장터 공고 item의 변경·등록 시각에서 최신성 비교값을 선택한 결과다. */
sealed interface NaraBidNoticeSourceVersionResult {
    data class Success(
        val sourceVersionAt: OffsetDateTime,
    ) : NaraBidNoticeSourceVersionResult

    data class Failure(
        val field: String,
        val message: String,
    ) : NaraBidNoticeSourceVersionResult
}

/**
 * chgDt가 있으면 반드시 이를 사용하고, 비어 있을 때만 rgstDt로 대체한다.
 * 나라장터가 제공하는 로컬 시각은 한국 시간으로 해석한다.
 */
fun selectNaraBidNoticeSourceVersion(
    chgDt: String?,
    rgstDt: String?,
): NaraBidNoticeSourceVersionResult {
    if (!chgDt.isNullOrBlank()) {
        return chgDt.toSourceVersion(CHG_DT)
    }
    if (!rgstDt.isNullOrBlank()) {
        return rgstDt.toSourceVersion(RGST_DT)
    }
    return NaraBidNoticeSourceVersionResult.Failure(
        field = RGST_DT,
        message = "공고 원본 버전을 계산할 chgDt와 rgstDt가 없습니다.",
    )
}

private fun String.toSourceVersion(field: String): NaraBidNoticeSourceVersionResult =
    try {
        NaraBidNoticeSourceVersionResult.Success(
            LocalDateTime
                .parse(this, NARA_DATE_TIME_FORMATTER)
                .atZone(NARA_ZONE_ID)
                .toOffsetDateTime(),
        )
    } catch (_: DateTimeParseException) {
        NaraBidNoticeSourceVersionResult.Failure(
            field = field,
            message = "공고 원본 버전 시각 형식이 올바르지 않습니다. field=$field",
        )
    }

private const val CHG_DT = "chgDt"
private const val RGST_DT = "rgstDt"
private val NARA_ZONE_ID = ZoneId.of("Asia/Seoul")
private val NARA_DATE_TIME_FORMATTER =
    DateTimeFormatter
        .ofPattern("uuuu-MM-dd HH:mm:ss")
        .withResolverStyle(ResolverStyle.STRICT)
