package kr.co.mate.mate_api.application.port.out.news

import kr.co.mate.mate_api.application.port.input.news.AdminNewsListPage
import kr.co.mate.mate_api.application.port.input.news.AdminNewsListQuery
import kr.co.mate.mate_api.application.port.input.news.NewsDraft
import kr.co.mate.mate_api.domain.news.NewsArticle
import kr.co.mate.mate_api.domain.news.NewsCategory
import kr.co.mate.mate_api.domain.news.NewsCursor
import kr.co.mate.mate_api.domain.news.NewsListItem
import kr.co.mate.mate_api.domain.news.NewsStatus
import java.time.OffsetDateTime

/** 글 저장과 공개 조회 쿼리를 분리하여 비공개 노출을 저장 경계에서도 막는다. */
interface NewsArticlePort {
    /**
     * 공개 글에서 커서보다 오래된 행을 찾는다.
     * @param category null이면 전체 분류
     * @param after null이면 최신 글부터
     * @param limit SQL에서 읽는 최대 행 수
     * @return 최초 발행 시각 및 글 ID 역순으로 정렬한 목록
     */
    fun list(
        category: NewsCategory?,
        after: NewsCursor?,
        limit: Int,
    ): List<NewsListItem>

    /**
     * 공개 여부와 관계없이 조건에 맞는 글 한 페이지와 전체 글 수를 읽는다.
     * @param query 상태·분류 필터와 페이지 위치
     * @return 수정 시각 역순, 같은 시각이면 글 ID 역순으로 정렬한 페이지
     */
    fun listForAdmin(query: AdminNewsListQuery): AdminNewsListPage

    /**
     * 글 ID로 단건을 찾는다.
     * @param id 찾을 글 ID
     * @param onlyPublished true이면 공개 글만 읽는다
     * @return 대상 조건에 해당하지 않으면 null
     */
    fun find(
        id: Long,
        onlyPublished: Boolean,
    ): NewsArticle?

    /**
     * 트랜잭션 종료까지 글의 수정 권한을 단일 요청으로 제한한다.
     * @param id 잠글 글 ID
     * @return 글이 없으면 null
     */
    fun lock(id: Long): NewsArticle?

    /**
     * 비공개 초안을 추가한다.
     * @param draft 추가할 글
     * @param principal 변경 이력에 기록할 인증 주체
     * @param now 서버에서 가져온 요청 처리 시각
     * @return DB에 저장된 초안
     */
    fun insert(
        draft: NewsDraft,
        principal: String,
        now: OffsetDateTime,
    ): NewsArticle

    /**
     * 호출자가 이미 잠근 글의 내용을 바꾼다.
     * @param id 같은 트랜잭션에서 잠근 ID
     * @param draft 새 내용과 분류
     * @param principal 신뢰한 변경 주체
     * @param now 서버 시각
     * @return 개정 번호가 증가한 글
     */
    fun update(
        id: Long,
        draft: NewsDraft,
        principal: String,
        now: OffsetDateTime,
    ): NewsArticle

    /**
     * 호출자가 이미 잠근 글의 공개 상태를 바꾼다. 최초 발행 시각은 이후 유지된다.
     * @param id 같은 트랜잭션에서 잠근 ID
     * @param status PUBLISHED 또는 UNPUBLISHED
     * @param principal 신뢰한 변경 주체
     * @param now 서버 시각
     * @return 개정 번호가 증가한 글
     */
    fun changeStatus(
        id: Long,
        status: NewsStatus,
        principal: String,
        now: OffsetDateTime,
    ): NewsArticle
}
