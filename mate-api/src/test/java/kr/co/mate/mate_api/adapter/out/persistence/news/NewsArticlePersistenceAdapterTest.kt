package kr.co.mate.mate_api.adapter.out.persistence.news

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.news.AdminNewsListQuery
import kr.co.mate.mate_api.application.port.out.news.NewsArticlePort
import kr.co.mate.mate_api.domain.news.NewsCategory
import kr.co.mate.mate_api.domain.news.NewsStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@SpringBootTest(
    properties = [
        "mate.admin-notification.scheduler-enabled=false",
        "mate.news.notification.scheduler-enabled=false",
    ],
)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class NewsArticlePersistenceAdapterTest {
    @Autowired private lateinit var articles: NewsArticlePort

    @Autowired private lateinit var jdbc: JdbcTemplate

    private val base = OffsetDateTime.parse("2026-11-24T00:00:00Z")

    @BeforeEach
    fun clear() {
        jdbc.execute("TRUNCATE mate_news_articles RESTART IDENTITY CASCADE")
    }

    @Test
    fun `관리자 목록은 모든 상태를 수정 시각 역순으로 읽고 같은 시각이면 ID 역순이다`() {
        val oldDraft = insert(NewsCategory.NOTICE, NewsStatus.DRAFT, updatedMinutes = 1)
        val published = insert(NewsCategory.UPDATE, NewsStatus.PUBLISHED, updatedMinutes = 3)
        val unpublished = insert(NewsCategory.NOTICE, NewsStatus.UNPUBLISHED, updatedMinutes = 3)
        val newestDraft = insert(NewsCategory.UPDATE, NewsStatus.DRAFT, updatedMinutes = 5)

        val page = articles.listForAdmin(AdminNewsListQuery(null, null, 0, 20))

        assertThat(page.items.map { it.id }).containsExactly(newestDraft, unpublished, published, oldDraft)
        assertThat(page.totalElements).isEqualTo(4)
        val draft = page.items.first()
        assertThat(draft.status).isEqualTo(NewsStatus.DRAFT)
        assertThat(draft.firstPublishedAt).isNull()
        assertThat(draft.updatedAt.toInstant()).isEqualTo(base.plusMinutes(5).toInstant())
        val hidden = page.items[1]
        assertThat(hidden.status).isEqualTo(NewsStatus.UNPUBLISHED)
        assertThat(hidden.firstPublishedAt?.toInstant()).isEqualTo(base.toInstant())
        assertThat(hidden.unpublishedAt?.toInstant()).isEqualTo(base.plusMinutes(3).toInstant())
    }

    @Test
    fun `상태와 분류로 거른 뒤 전체 건수와 페이지를 나눈다`() {
        val drafts = (1..5).map { insert(NewsCategory.NOTICE, NewsStatus.DRAFT, updatedMinutes = it.toLong()) }
        insert(NewsCategory.UPDATE, NewsStatus.DRAFT, updatedMinutes = 10)
        insert(NewsCategory.NOTICE, NewsStatus.PUBLISHED, updatedMinutes = 11)

        val second = articles.listForAdmin(AdminNewsListQuery(NewsStatus.DRAFT, NewsCategory.NOTICE, 1, 2))
        assertThat(second.items.map { it.id }).containsExactly(drafts[2], drafts[1])
        assertThat(second.totalElements).isEqualTo(5)
        assertThat(second.totalPages).isEqualTo(3)
        assertThat(second.hasNext).isTrue()

        val last = articles.listForAdmin(AdminNewsListQuery(NewsStatus.DRAFT, NewsCategory.NOTICE, 2, 2))
        assertThat(last.items.map { it.id }).containsExactly(drafts[0])
        assertThat(last.hasNext).isFalse()

        assertThat(articles.listForAdmin(AdminNewsListQuery(NewsStatus.DRAFT, null, 0, 20)).totalElements).isEqualTo(6)
        assertThat(articles.listForAdmin(AdminNewsListQuery(null, NewsCategory.NOTICE, 0, 20)).totalElements).isEqualTo(6)

        val beyond = articles.listForAdmin(AdminNewsListQuery(NewsStatus.UNPUBLISHED, null, 0, 20))
        assertThat(beyond.items).isEmpty()
        assertThat(beyond.totalElements).isZero()
        assertThat(beyond.totalPages).isZero()
    }

    /** DB 상태 제약을 만족하도록 발행 시각을 맞춰 글 한 건을 넣고 ID를 돌려준다. */
    private fun insert(
        category: NewsCategory,
        status: NewsStatus,
        updatedMinutes: Long,
    ): Long {
        val updatedAt = base.plusMinutes(updatedMinutes)
        val published = if (status == NewsStatus.DRAFT) null else base
        val unpublished = if (status == NewsStatus.UNPUBLISHED) updatedAt else null
        return requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO mate_news_articles(category, title, summary, body, status, first_published_at, published_at, unpublished_at,
                    created_principal, updated_principal, created_at, updated_at)
                VALUES (?, '제목', '요약', '본문', ?, ?, ?, ?, 'test', 'test', ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                category.name,
                status.name,
                published,
                published,
                unpublished,
                base,
                updatedAt,
            ),
        )
    }
}
