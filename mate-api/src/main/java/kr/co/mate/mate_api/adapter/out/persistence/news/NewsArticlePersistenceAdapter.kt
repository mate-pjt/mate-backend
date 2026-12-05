package kr.co.mate.mate_api.adapter.out.persistence.news

import kr.co.mate.mate_api.application.port.input.news.AdminNewsListPage
import kr.co.mate.mate_api.application.port.input.news.AdminNewsListQuery
import kr.co.mate.mate_api.application.port.input.news.NewsDraft
import kr.co.mate.mate_api.application.port.out.news.NewsArticlePort
import kr.co.mate.mate_api.domain.news.AdminNewsListItem
import kr.co.mate.mate_api.domain.news.NewsArticle
import kr.co.mate.mate_api.domain.news.NewsCategory
import kr.co.mate.mate_api.domain.news.NewsCursor
import kr.co.mate.mate_api.domain.news.NewsListItem
import kr.co.mate.mate_api.domain.news.NewsStatus
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 글의 공개 조회 및 변경에 필요한 jOOQ SQL을 실행한다. */
@Repository
class NewsArticlePersistenceAdapter(
    private val dsl: DSLContext,
) : NewsArticlePort {
    override fun list(
        category: NewsCategory?,
        after: NewsCursor?,
        limit: Int,
    ): List<NewsListItem> {
        // 분류와 시작점을 문자열에 합치지 않고 바인딩하고, 목록에서는 긴 본문을 읽지 않는다.
        val conditions = mutableListOf("status = 'PUBLISHED'")
        val args = mutableListOf<Any>()
        if (category != null) {
            conditions.add("category = ?")
            args.add(category.name)
        }
        if (after != null) {
            conditions.add("(first_published_at, id) < (?::timestamptz, ?)")
            args.add(after.publishedAt)
            args.add(after.id)
        }
        args.add(limit)
        val where = conditions.joinToString(" AND ")
        return dsl
            .fetch(
                "SELECT id, category, title, summary, first_published_at FROM mate_news_articles WHERE $where ORDER BY first_published_at DESC, id DESC LIMIT ?",
                *args.toTypedArray(),
            ).map { row ->
                NewsListItem(
                    requireNotNull(row.get("id", Long::class.javaObjectType)),
                    NewsCategory.valueOf(requireNotNull(row.get("category", String::class.java))),
                    requireNotNull(row.get("title", String::class.java)),
                    requireNotNull(row.get("summary", String::class.java)),
                    requireNotNull(row.get("first_published_at", OffsetDateTime::class.java)),
                )
            }
    }

    override fun listForAdmin(query: AdminNewsListQuery): AdminNewsListPage {
        // 상태와 분류는 문자열에 합치지 않고 바인딩한다. 전체 건수와 페이지는 같은 조건으로 따로 읽고 본문은 읽지 않는다.
        val conditions = mutableListOf<String>()
        val args = mutableListOf<Any>()
        if (query.status != null) {
            conditions.add("status = ?")
            args.add(query.status.name)
        }
        if (query.category != null) {
            conditions.add("category = ?")
            args.add(query.category.name)
        }
        val where = if (conditions.isEmpty()) "" else " WHERE " + conditions.joinToString(" AND ")
        val total = (dsl.fetchValue("SELECT count(*) FROM mate_news_articles$where", *args.toTypedArray()) as Number).toLong()
        // OFFSET은 Long으로 계산해 page와 size를 곱해도 넘치지 않게 한다.
        val items =
            dsl
                .fetch(
                    "SELECT id, category, title, summary, status, first_published_at, published_at, unpublished_at, updated_at " +
                        "FROM mate_news_articles$where ORDER BY updated_at DESC, id DESC LIMIT ? OFFSET ?",
                    *(args + listOf(query.size, query.page.toLong() * query.size)).toTypedArray(),
                ).map { row ->
                    AdminNewsListItem(
                        id = requireNotNull(row.get("id", Long::class.javaObjectType)),
                        category = NewsCategory.valueOf(requireNotNull(row.get("category", String::class.java))),
                        title = requireNotNull(row.get("title", String::class.java)),
                        summary = requireNotNull(row.get("summary", String::class.java)),
                        status = NewsStatus.valueOf(requireNotNull(row.get("status", String::class.java))),
                        firstPublishedAt = row.get("first_published_at", OffsetDateTime::class.java),
                        publishedAt = row.get("published_at", OffsetDateTime::class.java),
                        unpublishedAt = row.get("unpublished_at", OffsetDateTime::class.java),
                        updatedAt = requireNotNull(row.get("updated_at", OffsetDateTime::class.java)),
                    )
                }
        return AdminNewsListPage(items, query.page, query.size, total)
    }

    override fun find(
        id: Long,
        onlyPublished: Boolean,
    ): NewsArticle? {
        val suffix = if (onlyPublished) " AND status = 'PUBLISHED'" else ""
        return dsl.fetchOne("SELECT * FROM mate_news_articles WHERE id = ?$suffix", id)?.let(::article)
    }

    override fun lock(id: Long): NewsArticle? = dsl.fetchOne("SELECT * FROM mate_news_articles WHERE id = ? FOR UPDATE", id)?.let(::article)

    override fun insert(
        draft: NewsDraft,
        principal: String,
        now: OffsetDateTime,
    ): NewsArticle =
        article(
            requireNotNull(
                dsl.fetchOne(
                    """
                    INSERT INTO mate_news_articles(category, title, summary, body, created_principal, updated_principal, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz) RETURNING *
                    """.trimIndent(),
                    draft.category.name,
                    draft.content.title,
                    draft.content.summary,
                    draft.content.body,
                    principal,
                    principal,
                    now,
                    now,
                ),
            ),
        )

    override fun update(
        id: Long,
        draft: NewsDraft,
        principal: String,
        now: OffsetDateTime,
    ): NewsArticle =
        article(
            requireNotNull(
                dsl.fetchOne(
                    """
                    UPDATE mate_news_articles SET category = ?, title = ?, summary = ?, body = ?, updated_principal = ?,
                        updated_at = ?::timestamptz, revision = revision + 1 WHERE id = ? RETURNING *
                    """.trimIndent(),
                    draft.category.name,
                    draft.content.title,
                    draft.content.summary,
                    draft.content.body,
                    principal,
                    now,
                    id,
                ),
            ),
        )

    override fun changeStatus(
        id: Long,
        status: NewsStatus,
        principal: String,
        now: OffsetDateTime,
    ): NewsArticle {
        // 최초 발행 시각만 coalesce로 잠근다. 다시 발행한 시각은 관리자 이력으로만 남고 공개 순서를 바꾸지 않는다.
        val set =
            when (status) {
                NewsStatus.PUBLISHED ->
                    "first_published_at = coalesce(first_published_at, ?::timestamptz), published_at = ?::timestamptz, unpublished_at = NULL"
                NewsStatus.UNPUBLISHED -> "unpublished_at = ?::timestamptz"
                NewsStatus.DRAFT -> error("공개 상태 변경은 글을 초안으로 되돌리지 않습니다.")
            }
        val times = if (status == NewsStatus.PUBLISHED) listOf(now, now) else listOf(now)
        return article(
            requireNotNull(
                dsl.fetchOne(
                    "UPDATE mate_news_articles SET status = ?, $set, updated_principal = ?, updated_at = ?::timestamptz, " +
                        "revision = revision + 1 WHERE id = ? RETURNING *",
                    *(listOf(status.name) + times + listOf(principal, now, id)).toTypedArray(),
                ),
            ),
        )
    }

    private fun article(row: Record): NewsArticle =
        NewsArticle(
            id = requireNotNull(row.get("id", Long::class.javaObjectType)),
            category = NewsCategory.valueOf(requireNotNull(row.get("category", String::class.java))),
            title = requireNotNull(row.get("title", String::class.java)),
            summary = requireNotNull(row.get("summary", String::class.java)),
            body = requireNotNull(row.get("body", String::class.java)),
            status = NewsStatus.valueOf(requireNotNull(row.get("status", String::class.java))),
            revision = requireNotNull(row.get("revision", Long::class.javaObjectType)),
            firstPublishedAt = row.get("first_published_at", OffsetDateTime::class.java),
            publishedAt = row.get("published_at", OffsetDateTime::class.java),
            unpublishedAt = row.get("unpublished_at", OffsetDateTime::class.java),
            createdAt = requireNotNull(row.get("created_at", OffsetDateTime::class.java)),
            updatedAt = requireNotNull(row.get("updated_at", OffsetDateTime::class.java)),
        )
}
