package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import java.time.Instant

/** 원천의 실제 목록 업무와 등록/변경 조회 기준을 바인딩한다. */
data class NaraRangeGroupRequest(
    val sourceOperation: NaraSourceOperation,
    val queryType: NaraBidNoticeQueryType,
)

/** UTC 분 경계의 실제 선택이다. 서울 날짜 양끝 2000~9998년·최대31일·과거 여부는 application에서 검증한다. */
data class NaraRangeSelectionRequest(
    val windowStart: Instant,
    val windowEndExclusive: Instant,
    @field:Valid @field:Size(min = 1, max = 6) val expectedGroups: List<NaraRangeGroupRequest>,
)

/** 사유 없이 목록 미리보기만 요청한다. operation은 응답에서 BID_NOTICE_LIST로 고정된다. */
data class NaraRangePreviewRequest(
    @field:Valid val selection: NaraRangeSelectionRequest,
    val mode: NaraRangeRequestMode,
    @field:Min(1) @field:Max(1000) val pageSize: Int,
    val collectionProfile: NaraRangeCollectionProfile = NaraRangeCollectionProfile.LIST_ONLY,
)

/** 확인 시각은 클라이언트가 되돌려 보내는 값이며 서명된 발급 증명이 아니다. */
data class NaraRangePreviewConfirmationRequest(
    val previewedAt: Instant,
    @field:Pattern(regexp = "[0-9a-f]{64}") val stateFingerprint: String,
)

/** service actor를 본문으로 받지 않는다. requestKey는 인증 비밀이 아닌 응답 복원용 UUID다. */
data class NaraRangeCreateRequest(
    @field:Pattern(regexp = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}") val requestKey: String,
    @field:Valid val selection: NaraRangeSelectionRequest,
    val mode: NaraRangeRequestMode,
    @field:Min(1) @field:Max(1000) val pageSize: Int,
    @field:NotBlank @field:Size(max = 500) val reason: String,
    val forceConfirmed: Boolean,
    @field:Valid val preview: NaraRangePreviewConfirmationRequest,
    val collectionProfile: NaraRangeCollectionProfile = NaraRangeCollectionProfile.LIST_ONLY,
)

/**
 * HTTP 배열을 순서 없는 명시 그룹 선택으로 변환한다.
 * @receiver 사용자에게 표시된 UTC 선택이다.
 * @return 날짜를 절삭하지 않고 전달하는 application 선택이다.
 * @throws MateException 같은 그룹이 두 번 있으면 NRC001로 거절한다.
 */
fun NaraRangeSelectionRequest.toSelection(): NaraRangeSelection {
    if (expectedGroups.distinct().size != expectedGroups.size) throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
    return NaraRangeSelection(
        windowStart,
        windowEndExclusive,
        expectedGroups
            .map {
                NaraCollectionCoverageGroup(it.sourceOperation, it.queryType)
            }.toSet(),
    )
}

/**
 * 미리보기 HTTP 입력을 실행 없는 application 요청으로 바꾼다.
 * @receiver 바인딩된 목록 선택이다.
 * @return 원래 분 경계와 모드를 보존한 요청이다.
 */
fun NaraRangePreviewRequest.toCommand(): NaraRangePreviewCommand =
    NaraRangePreviewCommand(selection.toSelection().copy(collectionProfile = collectionProfile), mode, pageSize)

/**
 * 인증 경계가 제공한 service actor를 접수 본문과 결합한다.
 * @receiver 바인딩된 접수 본문이다.
 * @param actor 현재 인증된 주체의 이름이다. 사용자 입력 requestedBy가 아니다.
 * @return 일회성 확인과 업무 본문을 구분한 접수 command다.
 */
fun NaraRangeCreateRequest.toCommand(actor: String): NaraRangeCreateCommand =
    NaraRangeCreateCommand(
        requestKey,
        selection.toSelection().copy(collectionProfile = collectionProfile),
        mode,
        pageSize,
        reason,
        forceConfirmed,
        NaraRangePreviewConfirmation(preview.previewedAt, preview.stateFingerprint),
        actor,
    )
