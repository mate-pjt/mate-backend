package kr.co.mate.mate_api.adapter.input.web.news

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.application.port.input.news.NewsReadUseCase
import kr.co.mate.mate_api.domain.news.NewsCategory
import kr.co.mate.mate_api.domain.news.NewsCursor
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NewsErrorCode
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.OffsetDateTime

/** 현재 발행된 소식만 읽는 사용자 JSON API다. */
@Tag(name = "메이트 소식", description = "로그인하지 않아도 발행 글을 읽을 수 있습니다.")
@RestController
@RequestMapping("/api/v1/news")
class NewsController(
    private val news: NewsReadUseCase,
) {
    /**
     * 로그인 없이 최초 발행 최신순으로 제목을 열 건씩 읽는다.
     * @param category 생략하면 전체, 지정하면 UPDATE 또는 NOTICE
     * @param afterPublishedAt 다음 페이지 커서의 발행 시각. afterId와 함께 보내야 한다
     * @param afterId 같은 시각의 순서를 구분할 마지막 글 ID
     * @return 본문을 포함하지 않는 no-store 목록과 다음 커서
     */
    @Operation(
        summary = "메이트 소식 목록 읽기",
        description =
            "최초 발행 최신순으로 최대 10건을 반환합니다. 분류를 바꾸면 커서를 빼고 다시 조회하세요. " +
                "다음 페이지는 응답의 nextCursor.publishedAt과 nextCursor.id를 두 after 쿼리로 함께 전달합니다. " +
                "각 항목에는 카드에 보여 줄 한 줄 요약(summary)만 있고 본문은 없습니다.",
    )
    @ApiResponse(responseCode = "200", description = "공개 글 목록. 표시할 글이 없으면 items가 빈 배열입니다.")
    @GetMapping
    fun list(
        @RequestParam(required = false) category: NewsCategory?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) afterPublishedAt: OffsetDateTime?,
        @RequestParam(required = false) afterId: Long?,
    ): ResponseEntity<CommonResponse<NewsPageResponse>> {
        val cursor =
            when {
                afterPublishedAt == null && afterId == null -> null
                afterPublishedAt != null && afterId != null -> NewsCursor(afterPublishedAt, afterId)
                else -> throw MateException(NewsErrorCode.INVALID_INPUT)
            }
        val page = news.findPublished(category, cursor)
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(page.toResponse()))
    }

    /**
     * 현재 발행된 글의 본문만 읽는다. 임시저장·게시 중단·없는 ID는 같은 404다.
     * @param id 상세 화면이 가리키는 양수 글 ID
     * @return 직접 링크로 조회한 no-store 공개 상세
     */
    @Operation(
        summary = "메이트 소식 상세 읽기",
        description =
            "로그인 없이 공개 본문을 읽습니다. publishedAt은 다시 발행해도 최초 발행 날짜입니다. " +
                "body는 CommonMark 마크다운 원문이며 화면이 마크다운을 그립니다. HTML 태그는 그리지 않습니다(raw HTML 미허용).",
    )
    @ApiResponse(responseCode = "200", description = "발행 중인 소식")
    @ApiResponse(responseCode = "404", description = "미발행, 게시 중단 또는 존재하지 않는 글")
    @GetMapping("/{id}")
    fun detail(
        @PathVariable id: Long,
    ): ResponseEntity<CommonResponse<NewsDetailResponse>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(news.findPublishedDetail(id).toDetail()))
}
