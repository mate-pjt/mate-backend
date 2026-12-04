package kr.co.mate.mate_api.application.port.input.news

import kr.co.mate.mate_api.domain.news.AdminNewsListItem
import kr.co.mate.mate_api.domain.news.NewsArticle
import kr.co.mate.mate_api.domain.news.NewsCategory
import kr.co.mate.mate_api.domain.news.NewsContent
import kr.co.mate.mate_api.domain.news.NewsCursor
import kr.co.mate.mate_api.domain.news.NewsListItem
import kr.co.mate.mate_api.domain.news.NewsStatus

/** 사용자 목록과 다음 조회에 사용할 경계다. next가 null이면 더 읽을 행이 없다. */
data class NewsPage(
    val items: List<NewsListItem>,
    val next: NewsCursor?,
)

/**
 * 관리자 목록에서 고른 상태·분류와 페이지 위치다.
 * status나 category가 null이면 그 조건으로 거르지 않는다. page는 0부터 세고 size는 한 페이지의 글 수(1~100)다.
 */
data class AdminNewsListQuery(
    val status: NewsStatus?,
    val category: NewsCategory?,
    val page: Int,
    val size: Int,
) {
    companion object {
        const val DEFAULT_PAGE = 0
        const val DEFAULT_SIZE = 20
        const val MAX_SIZE = 100
    }
}

/** 관리자 목록 한 페이지와 조건에 맞는 전체 글 수다. 요청한 page가 마지막 페이지를 넘으면 items만 비어 있다. */
data class AdminNewsListPage(
    val items: List<AdminNewsListItem>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
) {
    val totalPages: Int
        get() = if (totalElements == 0L) 0 else ((totalElements + size - 1) / size).toInt()

    // page가 Int 최댓값이어도 넘치지 않도록 Long으로 더한다.
    val hasNext: Boolean
        get() = page.toLong() + 1 < totalPages
}

/** 신뢰한 관리자 인증으로 확인한 작성 주체다. 본문에서 받지 않는다. */
data class NewsActor(
    val principal: String,
    val operatorId: Long?,
)

/** 분류와 정규화가 끝난 제목/본문을 작성 또는 수정한다. */
data class NewsDraft(
    val category: NewsCategory,
    val content: NewsContent,
)

/** 로그인 여부와 무관하게 공개 상태인 글을 읽는 동작이다. */
interface NewsReadUseCase {
    /**
     * 최초 발행 최신순으로 발행 글을 열 건씩 읽는다.
     * @param category null이면 모든 공개 분류
     * @param after null이면 첫 페이지, 아니면 해당 행보다 오래된 글부터
     * @return 최대 10건의 목록과 필요할 때 다음 페이지 경계
     */
    fun findPublished(
        category: NewsCategory?,
        after: NewsCursor?,
    ): NewsPage

    /**
     * 요청 시점의 공개 글을 읽는다. 없는 글과 공개되지 않은 글은 같은 오류다.
     * @param id 양수 글 ID
     * @return 공개 글 한 건
     */
    fun findPublishedDetail(id: Long): NewsArticle
}

/** 관리자 글 변경. 클라이언트가 읽은 revision이 맞는 경우에만 새 상태를 만든다. */
interface NewsWriteUseCase {
    /**
     * 새 비공개 글을 작성한다.
     * @param draft 저장할 분류, 제목, 요약, 마크다운 본문
     * @param actor 신뢰 관리자 인증 주체
     * @return 생성된 초안과 시작 revision
     */
    fun create(
        draft: NewsDraft,
        actor: NewsActor,
    ): NewsArticle

    /**
     * 관리자에게 비공개 상태까지 포함한 글을 돌려준다. 존재하지 않으면 업무 오류다.
     * @param id 양수 글 ID
     * @return 요청한 글의 현재 상태와 revision
     */
    fun findForAdmin(id: Long): NewsArticle

    /**
     * 관리자에게 초안·발행·게시 중단 글을 모두 최근 수정 순으로 보여 준다. 수정 시각이 같으면 나중에 만든 글(ID가 큰 글)이 먼저다.
     * @param query 상태·분류 필터(null이면 전체)와 0부터 세는 페이지 위치
     * @return 요청한 페이지의 글과 조건에 맞는 전체 글 수. 맞는 글이 없으면 빈 items와 0건이다.
     */
    fun listForAdmin(query: AdminNewsListQuery): AdminNewsListPage

    /**
     * 글의 내용만 저장하며 발행 시각이나 기존 알림은 수정하지 않는다. revision이 달라지면 충돌이다.
     * @param id 양수 글 ID
     * @param revision 클라이언트가 읽은 양수 revision
     * @param draft 새 분류, 제목, 요약, 마크다운 본문
     * @param actor 신뢰 관리자 인증 주체
     * @return 수정된 글과 새 revision
     */
    fun update(
        id: Long,
        revision: Long,
        draft: NewsDraft,
        actor: NewsActor,
    ): NewsArticle

    /**
     * 글을 공개하거나 공개를 중단한다. 이미 요청한 상태면 기존 결과를 반환하며 새 알림을 만들지 않는다.
     * @param id 양수 글 ID
     * @param revision 상태가 달라질 때 비교할 이전 revision
     * @param publish true이면 발행하고 false이면 내린다
     * @param actor 신뢰 관리자 인증 주체
     * @return 해당 글의 저장 상태와 현재 revision
     */
    fun changePublication(
        id: Long,
        revision: Long,
        publish: Boolean,
        actor: NewsActor,
    ): NewsArticle
}
