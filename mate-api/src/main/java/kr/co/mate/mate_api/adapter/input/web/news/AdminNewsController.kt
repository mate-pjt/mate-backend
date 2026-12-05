package kr.co.mate.mate_api.adapter.input.web.news

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.application.port.input.news.AdminNewsListQuery
import kr.co.mate.mate_api.application.port.input.news.NewsActor
import kr.co.mate.mate_api.application.port.input.news.NewsDraft
import kr.co.mate.mate_api.application.port.input.news.NewsWriteUseCase
import kr.co.mate.mate_api.domain.news.NewsCategory
import kr.co.mate.mate_api.domain.news.NewsContent
import kr.co.mate.mate_api.domain.news.NewsStatus
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.springdoc.core.annotations.ParameterObject
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.net.URI

/** 관리자 목록의 필터와 페이지 조건을 받는다. status나 category를 생략하면 그 조건으로 거르지 않는다. */
data class AdminNewsListRequest(
    val status: NewsStatus? = null,
    val category: NewsCategory? = null,
    @field:Min(0)
    val page: Int = AdminNewsListQuery.DEFAULT_PAGE,
    @field:Min(1)
    @field:Max(AdminNewsListQuery.MAX_SIZE.toLong())
    val size: Int = AdminNewsListQuery.DEFAULT_SIZE,
)

/** 새 글의 분류, 제목, 한 줄 요약, 마크다운 본문을 받는다. body는 CommonMark 원문이며 raw HTML은 허용하지 않는다. 작성자를 받지 않는다. */
data class NewsDraftRequest(
    val category: NewsCategory,
    val title: String,
    val summary: String,
    val body: String,
)

/** 관리자가 읽은 revision을 바탕으로 글 내용을 전체 변경한다. */
data class NewsEditRequest(
    val expectedRevision: Long,
    val category: NewsCategory,
    val title: String,
    val summary: String,
    val body: String,
)

/** 관리자가 읽은 revision을 바탕으로 공개 여부를 변경한다. */
data class NewsPublicationRequest(
    val expectedRevision: Long,
)

/** 기존 내부 관리자 인증 경로에서 소식을 작성하고 상태를 바꾼다. */
@Tag(name = "관리자 · 메이트 소식", description = "인가된 관리 경로에서 초안을 작성하고 발행 상태를 바꿉니다.")
@RestController
@RequestMapping("/api/v1/admin/news")
class AdminNewsController(
    private val news: NewsWriteUseCase,
    private val actors: AdminRequestActorResolver,
    private val internalApi: InternalApiProperties,
) {
    /**
     * 관리자 소식 요청을 처리하기 전에 실제 내부 인증 설정이 존재하는지 확인한다.
     *
     * 다른 내부 API의 무인증 로컬 편의 모드는 소식 발행에 허용하지 않는다. 요청 값의
     * 일치 여부는 기존 내부 보안 필터가 검사하며, 이 메서드는 설정 누락만 차단한다.
     * @throws MateException 내부 인증 토큰이 설정되지 않은 경우
     */
    @ModelAttribute
    fun requireConfiguredAuthentication() {
        if (internalApi.ingestionToken.isBlank()) throw MateException(GlobalErrorCode.UNAUTHORIZED)
    }

    /**
     * 관리자 목록 화면에 초안·발행·게시 중단 글을 함께 내려준다. 응답은 캐시하지 않는다.
     * @param request 상태·분류 필터와 페이지 조건. 형식이 틀리거나 범위를 벗어나면 400 C001이다.
     * @return 최근 수정 순 한 페이지와 전체 건수
     */
    @Operation(
        summary = "관리자 메이트 소식 목록",
        description =
            "초안·발행·게시 중단 글을 모두 최근 수정 순(updatedAt 역순, 같으면 id 역순)으로 조회합니다. " +
                "status와 category로 좁힐 수 있습니다. page는 0부터, size는 1~100(기본 20)입니다. 본문은 상세에서 읽습니다.",
    )
    @ApiResponse(responseCode = "200", description = "관리자 소식 목록 한 페이지와 전체 건수")
    @ApiResponse(responseCode = "400", description = "지원하지 않는 status·category 값 또는 page·size 범위 오류(C001)")
    @GetMapping
    fun list(
        @Valid @ParameterObject @ModelAttribute request: AdminNewsListRequest,
    ): ResponseEntity<CommonResponse<AdminNewsListResponse>> =
        ok(news.listForAdmin(AdminNewsListQuery(request.status, request.category, request.page, request.size)).toResponse())

    /**
     * 초안을 만든 뒤 수정 화면에서 사용할 URL과 저장 상태를 내려준다.
     * @param request 분류, 제목, 한 줄 요약, 마크다운 본문
     * @param authentication 내부 관리자 경계가 확인한 인증 주체
     * @return 새 초안 201과 관리자 상세 위치
     */
    @Operation(
        summary = "메이트 소식 초안 작성",
        description = "비공개 초안을 만듭니다. summary는 필수 한 줄(1~200자), body는 마크다운 원문입니다. raw HTML은 허용하지 않습니다. 발행이나 알림은 시작하지 않습니다.",
    )
    @ApiResponse(responseCode = "201", description = "저장한 초안과 수정에 사용할 Location")
    @PostMapping
    fun create(
        @RequestBody request: NewsDraftRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminNewsResponse>> {
        val created =
            news
                .create(
                    NewsDraft(request.category, NewsContent(request.title, request.summary, request.body)),
                    actor(authentication),
                ).toAdmin()
        return ResponseEntity
            .created(
                URI.create("/api/v1/admin/news/${created.id}"),
            ).cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(created))
    }

    /**
     * 관리자에게 비공개 상태까지 포함한 최신 글을 내려준다.
     * @param id 관리자 화면에서 연 글의 ID
     * @return 현재 저장 상태와 버전
     */
    @Operation(summary = "관리자 메이트 소식 상세", description = "공개 여부와 관계없이 현재 상태와 수정에 사용할 revision을 조회합니다.")
    @ApiResponse(responseCode = "200", description = "관리자 소식 상세")
    @ApiResponse(responseCode = "404", description = "존재하지 않는 글")
    @GetMapping("/{id}")
    fun detail(
        @PathVariable id: Long,
    ): ResponseEntity<CommonResponse<AdminNewsResponse>> = ok(news.findForAdmin(id).toAdmin())

    /**
     * 본문과 제목을 저장한다. 이 요청은 발행이나 알림 발송을 수행하지 않는다.
     * @param id 수정할 글 ID
     * @param request 새 내용과 관리자가 읽은 revision
     * @param authentication 인증으로 확인된 변경 주체
     * @return 편집 후 글 상태
     */
    @Operation(summary = "메이트 소식 수정", description = "현재 revision을 사용해 제목·요약·마크다운 본문을 수정합니다. 사용자에게 새 알림을 보내지 않습니다.")
    @ApiResponse(responseCode = "200", description = "수정 후 글과 새 revision")
    @ApiResponse(responseCode = "404", description = "존재하지 않는 글")
    @ApiResponse(responseCode = "409", description = "다른 관리자가 먼저 변경함. 다시 읽고 수정하세요.")
    @PatchMapping("/{id}")
    fun edit(
        @PathVariable id: Long,
        @RequestBody request: NewsEditRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminNewsResponse>> =
        ok(
            news
                .update(
                    id,
                    request.expectedRevision,
                    NewsDraft(request.category, NewsContent(request.title, request.summary, request.body)),
                    actor(authentication),
                ).toAdmin(),
        )

    /**
     * 글을 발행한다. 완료 응답은 글 공개를 뜻하며 수신자에게 알림 저장이 끝났다는 뜻은 아니다.
     * @param id 공개할 글 ID
     * @param request 관리자가 확인한 revision
     * @param authentication 인증으로 확인된 발행 주체
     * @return 공개 후 상태와 버전
     */
    @Operation(
        summary = "메이트 소식 발행",
        description = "글을 공개합니다. 최초 발행만 기존 인앱 알림에 접수할 작업을 저장합니다. 이 요청의 성공은 알림 수신 완료를 뜻하지 않습니다.",
    )
    @ApiResponse(responseCode = "200", description = "발행하거나 이미 발행한 글의 현재 상태")
    @ApiResponse(responseCode = "404", description = "존재하지 않는 글")
    @ApiResponse(responseCode = "409", description = "상태 변경에 필요한 revision이 현재 값과 다름")
    @PostMapping("/{id}/publish")
    fun publish(
        @PathVariable id: Long,
        @RequestBody request: NewsPublicationRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminNewsResponse>> =
        ok(news.changePublication(id, request.expectedRevision, true, actor(authentication)).toAdmin())

    /**
     * 발행 글의 노출을 중단한다. 이미 보낸 알림함 기록은 지우지 않는다.
     * @param id 내릴 글 ID
     * @param request 관리자가 확인한 revision
     * @param authentication 인증으로 확인된 중단 주체
     * @return 현재 비공개 상태와 버전
     */
    @Operation(
        summary = "메이트 소식 게시 중단",
        description = "글을 목록에서 숨기고 공개 상세를 404로 바꿉니다. 이미 보낸 기존 인앱 알림 기록은 유지합니다.",
    )
    @ApiResponse(responseCode = "200", description = "게시를 중단하거나 이미 비공개로 내린 글의 현재 상태")
    @ApiResponse(responseCode = "404", description = "존재하지 않는 글")
    @ApiResponse(responseCode = "409", description = "초안 또는 현재 값과 다른 revision")
    @PostMapping("/{id}/unpublish")
    fun unpublish(
        @PathVariable id: Long,
        @RequestBody request: NewsPublicationRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminNewsResponse>> =
        ok(news.changePublication(id, request.expectedRevision, false, actor(authentication)).toAdmin())

    private fun actor(authentication: Authentication): NewsActor =
        actors.resolve(authentication).let { NewsActor(it.principal, it.operatorId) }

    private fun <T> ok(response: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(response))
}
