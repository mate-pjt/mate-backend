package kr.co.mate.mate_api.domain.news

import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NewsErrorCode
import java.time.OffsetDateTime

/** 사용자 화면에 노출하는 소식 분류다. 내린 글은 별도 분류가 아니다. */
enum class NewsCategory { UPDATE, NOTICE }

/** 글의 공개 여부와 작성 단계를 표현한다. */
enum class NewsStatus { DRAFT, PUBLISHED, UNPUBLISHED }

/**
 * 제목, 목록 카드에 보여 줄 한 줄 요약, 마크다운 본문이다. 제목은 기존 인앱 알림이 저장할 수 있는 한 줄 범위를 사용한다.
 * 본문은 CommonMark 마크다운 원문이며 서버는 HTML로 바꾸지 않는다. 화면은 마크다운을 그리고 HTML 태그는 그리지 않는다(raw HTML 미허용).
 */
class NewsContent(
    rawTitle: String,
    rawSummary: String,
    rawBody: String,
) {
    val title: String = normalize(rawTitle, 300, false)
    val summary: String = normalize(rawSummary, 200, false)
    val body: String = normalize(rawBody, 20000, true)

    /** DB와 이후 알림에서 동일하게 처리할 수 있는 Unicode 문자만 받는다. 제목과 요약의 멀티라인은 금지한다. */
    private fun normalize(
        raw: String,
        max: Int,
        multiline: Boolean,
    ): String {
        val value = raw.replace("\r\n", "\n").trim()
        if (value.codePointCount(0, value.length) !in 1..max ||
            value.codePoints().anyMatch {
                val isNewline = it == 0x0a || it == 0x09
                (it in 0..31 && !(multiline && isNewline)) ||
                    it in 0x7f..0x9f ||
                    it in 0xd800..0xdfff ||
                    (!multiline && it in 0x2028..0x2029)
            }
        ) {
            throw MateException(NewsErrorCode.INVALID_INPUT)
        }
        return value
    }
}

/** 운영자가 저장한 글. 읽기 API는 이 중 공개 항목만 내려준다. */
data class NewsArticle(
    val id: Long,
    val category: NewsCategory,
    val title: String,
    val summary: String,
    /** CommonMark 마크다운 원문. */
    val body: String,
    val status: NewsStatus,
    val revision: Long,
    val firstPublishedAt: OffsetDateTime?,
    val publishedAt: OffsetDateTime?,
    val unpublishedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

/** 목록용 행. 본문은 목록에서 읽지 않는다. */
data class NewsListItem(
    val id: Long,
    val category: NewsCategory,
    val title: String,
    val summary: String,
    val publishedAt: OffsetDateTime,
)

/** 관리자 목록의 한 행. 본문과 처리 주체는 읽지 않고, 아직 발행하지 않았거나 내리지 않은 글의 시각은 null이다. */
data class AdminNewsListItem(
    val id: Long,
    val category: NewsCategory,
    val title: String,
    val summary: String,
    val status: NewsStatus,
    val firstPublishedAt: OffsetDateTime?,
    val publishedAt: OffsetDateTime?,
    val unpublishedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime,
)

/** 페이지를 자르는 최초 발행 시각과 같은 시각의 글을 순서대로 읽기 위한 ID다. */
data class NewsCursor(
    val publishedAt: OffsetDateTime,
    val id: Long,
) {
    init {
        if (id <= 0) throw MateException(NewsErrorCode.INVALID_INPUT)
    }
}
