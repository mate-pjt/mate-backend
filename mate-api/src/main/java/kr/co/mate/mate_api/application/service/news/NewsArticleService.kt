package kr.co.mate.mate_api.application.service.news

import kr.co.mate.mate_api.application.port.input.news.AdminNewsListPage
import kr.co.mate.mate_api.application.port.input.news.AdminNewsListQuery
import kr.co.mate.mate_api.application.port.input.news.NewsActor
import kr.co.mate.mate_api.application.port.input.news.NewsDraft
import kr.co.mate.mate_api.application.port.input.news.NewsPage
import kr.co.mate.mate_api.application.port.input.news.NewsReadUseCase
import kr.co.mate.mate_api.application.port.input.news.NewsWriteUseCase
import kr.co.mate.mate_api.application.port.out.news.NewsArticlePort
import kr.co.mate.mate_api.application.port.out.news.NewsNotificationOutboxPort
import kr.co.mate.mate_api.application.port.out.news.NewsNotificationSnapshot
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.news.NewsArticle
import kr.co.mate.mate_api.domain.news.NewsCategory
import kr.co.mate.mate_api.domain.news.NewsCursor
import kr.co.mate.mate_api.domain.news.NewsStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NewsErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 공개 글 읽기와 관리자의 글 변경을 인증 및 저장 거래에 연결한다. */
@Service
@Transactional(readOnly = true)
class NewsArticleService(
    private val articles: NewsArticlePort,
    private val outbox: NewsNotificationOutboxPort,
    private val clock: Clock,
) : NewsReadUseCase,
    NewsWriteUseCase {
    override fun findPublished(
        category: NewsCategory?,
        after: NewsCursor?,
    ): NewsPage {
        val size = 10
        val selected = articles.list(category, after, size + 1)
        val items = selected.take(size)
        val next = if (selected.size > size) items.last().let { NewsCursor(it.publishedAt, it.id) } else null
        return NewsPage(items, next)
    }

    override fun findPublishedDetail(id: Long): NewsArticle {
        requireId(id)
        return articles.find(id, onlyPublished = true) ?: notFound()
    }

    @Transactional
    override fun create(
        draft: NewsDraft,
        actor: NewsActor,
    ): NewsArticle = articles.insert(draft, actor.principal, OffsetDateTime.now(clock))

    override fun findForAdmin(id: Long): NewsArticle {
        requireId(id)
        return articles.find(id, onlyPublished = false) ?: notFound()
    }

    override fun listForAdmin(query: AdminNewsListQuery): AdminNewsListPage = articles.listForAdmin(query)

    @Transactional
    override fun update(
        id: Long,
        revision: Long,
        draft: NewsDraft,
        actor: NewsActor,
    ): NewsArticle {
        requireId(id)
        requireId(revision)
        val current = articles.lock(id) ?: notFound()
        checkRevision(current, revision)
        return articles.update(id, draft, actor.principal, timeFor(current))
    }

    @Transactional
    override fun changePublication(
        id: Long,
        revision: Long,
        publish: Boolean,
        actor: NewsActor,
    ): NewsArticle {
        requireId(id)
        requireId(revision)
        // 글 잠금 아래 상태와 revision을 읽어 동시 최초 발행이 두 개의 전환을 만들지 못하게 한다.
        val current = articles.lock(id) ?: notFound()
        val target = if (publish) NewsStatus.PUBLISHED else NewsStatus.UNPUBLISHED
        if (current.status == target) return current
        checkRevision(current, revision)
        if (!publish && current.status == NewsStatus.DRAFT) throw MateException(NewsErrorCode.NOT_PUBLISHED)
        val now = timeFor(current)
        val changed = articles.changeStatus(id, target, actor.principal, now)
        // 글과 한 개의 발송 입력을 같은 거래에 반영한다. 오타 수정이나 재발행으로 이전 입력을 바꾸지 않는다.
        if (publish && current.firstPublishedAt == null) {
            val actionPath = "/news/$id"
            val request = AdminNotificationContent(changed.title, "새 메이트 소식이 올라왔어요.", actionPath)
            outbox.enqueue(
                NewsNotificationSnapshot(
                    articleId = id,
                    requestKey = UUID.randomUUID(),
                    title = request.title,
                    body = request.body,
                    actionPath = actionPath,
                    publisherPrincipal = actor.principal,
                    publisherOperatorId = actor.operatorId,
                ),
                now,
            )
        }
        return changed
    }

    /** 이미 기록한 글의 시각보다 서버 시계가 잠시 뒤로 움직여도 상태 이력은 역순이 되지 않는다. */
    private fun timeFor(article: NewsArticle): OffsetDateTime = maxOf(OffsetDateTime.now(clock), article.updatedAt)

    /** 다른 편집자가 먼저 저장했다면 요청 내용을 덮어쓰지 않는다. */
    private fun checkRevision(
        article: NewsArticle,
        revision: Long,
    ) {
        if (article.revision != revision) throw MateException(NewsErrorCode.REVISION_CONFLICT)
    }

    private fun requireId(value: Long) {
        if (value <= 0) invalid()
    }

    private fun invalid(): Nothing = throw MateException(NewsErrorCode.INVALID_INPUT)

    private fun notFound(): Nothing = throw MateException(NewsErrorCode.NOT_FOUND)
}
