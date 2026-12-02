package kr.co.mate.mate_api.adapter.input.web.news

import kr.co.mate.mate_api.application.port.input.news.NewsPage
import kr.co.mate.mate_api.domain.news.NewsArticle
import kr.co.mate.mate_api.domain.news.NewsCategory
import kr.co.mate.mate_api.domain.news.NewsStatus
import java.time.OffsetDateTime

/** 발행 상태의 글만 내려주는 사용자 상세 형식이다. body는 CommonMark 마크다운 원문이다. 화면은 마크다운을 그리고 HTML 태그는 그리지 않는다(raw HTML 미허용). 공개 시각은 최초 발행을 뜻한다. */
data class NewsDetailResponse(
    val id: Long,
    val category: NewsCategory,
    val title: String,
    val summary: String,
    val body: String,
    val publishedAt: OffsetDateTime,
)

/** 소식 목록에는 카드에 보여 줄 한 줄 요약만 있고 본문과 운영자 정보가 없다. */
data class NewsItemResponse(
    val id: Long,
    val category: NewsCategory,
    val title: String,
    val summary: String,
    val publishedAt: OffsetDateTime,
)

/** 다음 요청의 afterPublishedAt과 afterId로 전달하는 공개 목록의 끝 행이다. */
data class NewsCursorResponse(
    val publishedAt: OffsetDateTime,
    val id: Long,
)

/** 소식 목록 응답. nextCursor가 없으면 마지막 페이지다. */
data class NewsPageResponse(
    val items: List<NewsItemResponse>,
    val nextCursor: NewsCursorResponse?,
)

/** 도메인 목록의 공개 필드만 HTTP 형식으로 변환한다. */
internal fun NewsPage.toResponse(): NewsPageResponse =
    NewsPageResponse(
        items.map { NewsItemResponse(it.id, it.category, it.title, it.summary, it.publishedAt) },
        next?.let { NewsCursorResponse(it.publishedAt, it.id) },
    )

/** 수정 화면의 상태와 다른 요청이 먼저 수정했는지 확인할 revision을 돌려준다. */
data class AdminNewsResponse(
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
    val updatedAt: OffsetDateTime,
)

/** 공개 상세는 공개 시각이 있는 행만 변환한다. */
internal fun NewsArticle.toDetail(): NewsDetailResponse =
    NewsDetailResponse(id, category, title, summary, body, requireNotNull(firstPublishedAt))

/** 관리자에게 저장된 글 상태를 전달하고 서버 처리 주체는 응답에 싣지 않는다. */
internal fun NewsArticle.toAdmin(): AdminNewsResponse =
    AdminNewsResponse(id, category, title, summary, body, status, revision, firstPublishedAt, publishedAt, unpublishedAt, updatedAt)
