package kr.co.mate.mate_api.adapter.input.web.bidnoticealert

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertCategoryCountsResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertItemResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertStatusQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertStatusResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertUseCase
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ChangeAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ReleaseAccountBidNoticeAlertsCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/** 로그인 계정 본인의 공고별 알림 상태와 활성 등록 관리 목록, 알림 일괄 해제를 제공한다. */
@Validated
@RestController
class AccountBidNoticeAlertController(
    private val useCase: AccountBidNoticeAlertUseCase,
) {
    /**
     * 인증 계정에 공고 알림을 등록한다.
     *
     * @param principal 알림을 소유할 인증 계정
     * @param bidNoticeId 등록할 공고 ID. 양수여야 하며 삭제되지 않은 공고여야 한다.
     * @return 활성 상태와 서버가 확정한 이번 등록 시작 시각
     *
     * 미인증·비활성 계정, 잘못된 ID, 미존재·삭제 공고는 공통 오류 응답으로 거부한다.
     */
    @PutMapping("/api/v1/me/bid-notice-alerts/{bidNoticeId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun activate(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive bidNoticeId: Long,
    ): ResponseEntity<CommonResponse<AccountBidNoticeAlertStatusResponse>> =
        ok(useCase.activate(ChangeAccountBidNoticeAlertCommand(principal.accountId, bidNoticeId)).toResponse())

    /**
     * 인증 계정의 공고 알림을 해제하되 기존 등록 이력과 이미 생성된 알림은 보존한다.
     *
     * @param principal 알림을 소유한 인증 계정
     * @param bidNoticeId 해제할 공고 ID. 양수여야 한다.
     * @return 비활성 상태와 마지막 등록 시작 시각. 등록 이력이 없으면 시작 시각은 null이다.
     *
     * 등록 이력이나 사용 가능한 공고가 없어도 비활성 상태로 수렴하며, 계정·입력 오류만 거부한다.
     */
    @DeleteMapping("/api/v1/me/bid-notice-alerts/{bidNoticeId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun deactivate(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive bidNoticeId: Long,
    ): ResponseEntity<CommonResponse<AccountBidNoticeAlertStatusResponse>> =
        ok(useCase.deactivate(ChangeAccountBidNoticeAlertCommand(principal.accountId, bidNoticeId)).toResponse())

    /**
     * 인증 계정에 속한 한 공고의 알림 상태를 조회한다.
     *
     * @param principal 알림을 소유한 인증 계정
     * @param bidNoticeId 조회할 공고 ID. 양수여야 한다.
     * @return 현재 활성 여부와 마지막 등록 시작 시각. 등록 이력이 없으면 시작 시각은 null이다.
     *
     * 공고가 삭제됐으면 등록 이력이 남아 있어도 비활성으로 반환한다.
     */
    @GetMapping("/api/v1/me/bid-notice-alerts/{bidNoticeId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getStatus(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive bidNoticeId: Long,
    ): ResponseEntity<CommonResponse<AccountBidNoticeAlertStatusResponse>> =
        ok(useCase.getStatus(AccountBidNoticeAlertStatusQuery(principal.accountId, bidNoticeId)).toResponse())

    /**
     * 인증 계정의 활성 공고 알림을 분류별 또는 전체로 조회한다.
     *
     * @param principal 알림을 소유한 인증 계정
     * @param category 조회할 배타적 공고 분류. 생략하면 다섯 분류를 합친 전체 목록이며 각 항목의 분류는 항목에 담긴다.
     * @param page 0부터 시작하는 페이지 번호
     * @param size 페이지당 항목 수. 1 이상 100 이하여야 한다.
     * @return 요청한 페이지와 동일한 조회 시점·DB snapshot에서 계산한 전체 분류별 공고 수
     *
     * 범위를 벗어난 페이지는 오류가 아니라 빈 content로 반환하고 분류별 공고 수는 그대로 제공한다.
     */
    @GetMapping("/api/v1/me/bid-notice-alerts", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getPage(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestParam(required = false) category: AccountBidNoticeAlertCategory?,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) size: Int,
    ): ResponseEntity<CommonResponse<AccountBidNoticeAlertPageResponse>> =
        ok(useCase.getPage(AccountBidNoticeAlertPageQuery(principal.accountId, category, page, size)).toResponse())

    /**
     * 인증 계정의 공고 알림을 선택한 공고 또는 전체 범위로 한 번에 해제한다.
     *
     * @param principal 알림을 소유한 인증 계정. 본문의 계정 ID는 허용하지 않는다.
     * @param body scope와 선택 공고 ID만 허용하는 JSON 객체. 문자열 숫자·실수·0 이하·1,000개 초과·다른 키는 400으로 거절한다.
     * @return 실제 해제 수와 해제 직후 분류별 공고 수
     */
    @PostMapping("/api/v1/me/bid-notice-alert-releases", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun release(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestBody body: JsonNode,
    ): ResponseEntity<CommonResponse<AccountBidNoticeAlertReleaseResponse>> {
        val request = AccountBidNoticeAlertReleaseRequest.fromJson(body)
        val result = useCase.release(ReleaseAccountBidNoticeAlertsCommand(principal.accountId, request.scope, request.bidNoticeIds))
        return ok(AccountBidNoticeAlertReleaseResponse(result.releasedCount, result.counts.toResponse()))
    }

    private fun <T> ok(body: T): ResponseEntity<CommonResponse<T>> = ResponseEntity.ok(CommonResponse.success(body))
}

/** 서버가 확정한 활성 여부와 현재 또는 마지막 활성 주기의 시작 시각이며, 등록 이력이 없으면 시각은 null이다. */
data class AccountBidNoticeAlertStatusResponse(
    val bidNoticeId: Long,
    val active: Boolean,
    val registeredAt: OffsetDateTime?,
)

/** 요청 분류의 page와 고유 공고 수, 모든 분류 count를 같은 요청 시각과 DB snapshot 기준으로 제공한다. */
data class AccountBidNoticeAlertPageResponse(
    val content: List<AccountBidNoticeAlertItemResponse>,
    /** 요청한 분류. 분류를 생략한 전체 조회이면 null이다. */
    val category: AccountBidNoticeAlertCategory?,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val counts: AccountBidNoticeAlertCategoryCountsResponse,
)

/** 요청 시각에 확정한 진행 상태·배타적 분류와 알림 등록 시작 시각을 함께 제공한다. */
data class AccountBidNoticeAlertItemResponse(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val noticeName: String,
    val status: BidNoticeStatus,
    val progressState: BidNoticeProgressState,
    val category: AccountBidNoticeAlertCategory,
    val bidBeginAt: OffsetDateTime?,
    val bidCloseAt: OffsetDateTime?,
    val openAt: OffsetDateTime?,
    val registeredAt: OffsetDateTime,
)

/** 고유 공고의 다섯 분류별 건수이며 total은 각 분류 수의 합과 같다. */
data class AccountBidNoticeAlertCategoryCountsResponse(
    val total: Long,
    val general: Long,
    val corrected: Long,
    val closed: Long,
    val resultCompleted: Long,
    val cancelled: Long,
)

private fun AccountBidNoticeAlertStatusResult.toResponse() = AccountBidNoticeAlertStatusResponse(bidNoticeId, active, registeredAt)

private fun AccountBidNoticeAlertPageResult.toResponse() =
    AccountBidNoticeAlertPageResponse(
        content.map { it.toResponse() },
        category,
        page,
        size,
        totalElements,
        totalPages,
        counts.toResponse(),
    )

private fun AccountBidNoticeAlertItemResult.toResponse() =
    AccountBidNoticeAlertItemResponse(
        bidNoticeId,
        bidNtceNo,
        bidNtceOrd,
        noticeName,
        status,
        progressState,
        category,
        bidBeginAt,
        bidCloseAt,
        openAt,
        registeredAt,
    )

private fun AccountBidNoticeAlertCategoryCountsResult.toResponse() =
    AccountBidNoticeAlertCategoryCountsResponse(total, general, corrected, closed, resultCompleted, cancelled)
