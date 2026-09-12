package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionPreviewUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestDetailResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeTargetResult
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeIntervalKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanSummary
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlannedInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlannedTarget
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import kr.co.mate.mate_api.global.security.InternalAdminRequestActorResolver
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

/** 실제 내부 인증과 HTTP 변환만 검증하며 범위 정책·저장 멱등성의 서비스 테스트를 대신하지 않는다. */
@WebMvcTest(
    NaraRangeCollectionController::class,
    properties = ["mate.internal-api.ingestion-token=mat225-range-test-only", "mate.internal-api.token-required=true"],
)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, InternalAdminRequestActorResolver::class)
class NaraRangeCollectionControllerTest {
    @Test
    fun `detail profile input and response remain distinct from list coverage operation`() {
        doAnswer {
            val command = it.getArgument<NaraRangePreviewCommand>(0)
            assertThat(command.selection.collectionProfile).isEqualTo(NaraRangeCollectionProfile.LIST_WITH_DETAILS)
            assertThat(command.mode).isEqualTo(NaraRangeRequestMode.FORCE)
            previewResult().let { result -> result.copy(plan = result.plan.copy(selection = command.selection, mode = command.mode)) }
        }.`when`(previewUseCase).preview(anyPreviewCommand())
        val body = previewJson().replace("MISSING_ONLY", "FORCE").dropLast(1) + ",\"collectionProfile\":\"LIST_WITH_DETAILS\"}"
        mvc
            .perform(postJson(previewPath, body))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.collectionProfile").value("LIST_WITH_DETAILS"))
            .andExpect(jsonPath("$.data.operation").value("BID_NOTICE_LIST"))
            .andExpect(jsonPath("$.data.expectedOperations.length()").value(5))
            .andExpect(jsonPath("$.data.expectedOperations[4]").value("BID_RESULT"))
    }

    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var previewUseCase: NaraRangeCollectionPreviewUseCase

    @MockitoBean private lateinit var createUseCase: NaraRangeCollectionCreateUseCase

    @MockitoBean private lateinit var queryUseCase: NaraRangeCollectionQueryUseCase

    private val basePath = "/api/v1/admin/nara/range-collection-requests"
    private val previewPath = "/api/v1/admin/nara/range-collection-previews"
    private val requestKey = "11000000-0000-4000-8000-000000000001"
    private val requestId = 9_007_199_254_740_993L
    private val targetId = 9_007_199_254_740_995L
    private val start = Instant.parse("2026-09-01T15:00:00Z")
    private val end = Instant.parse("2026-09-02T15:00:00Z")
    private val previewedAt = Instant.parse("2026-09-09T00:00:00Z")
    private val fingerprint = "a".repeat(64)
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val selection = NaraRangeSelection(start, end, setOf(group))
    private val window = NaraCoverageInterval(start, end)
    private val summary = NaraRangePlanSummary(86_400, 86_400, 0, 0, 1, 1, 0, 0, 1, true)
    private val groupJson = """{"sourceOperation":"GET_BID_PBLANC_LIST_INFO_CNSTWK","queryType":"REGISTERED_AT"}"""

    @Test
    @DisplayName("사유와 actor 없는 미리보기는 200으로 선택과 실행 전 계획을 반환한다")
    fun preview_validSelectionWithoutActor_returnsPlanOnly() {
        doAnswer {
            assertThat(it.getArgument<NaraRangePreviewCommand>(0))
                .isEqualTo(NaraRangePreviewCommand(selection, NaraRangeRequestMode.MISSING_ONLY, 100))
            previewResult()
        }.`when`(previewUseCase).preview(anyPreviewCommand())

        mvc
            .perform(postJson(previewPath, previewJson()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.collectionProfile").value("LIST_ONLY"))
            .andExpect(jsonPath("$.data.expectedOperations[0]").value("BID_NOTICE_LIST"))
            .andExpect(jsonPath("$.data.previewedAt").value(previewedAt.toString()))
            .andExpect(jsonPath("$.data.expiresAt").value(previewedAt.plusSeconds(120).toString()))
            .andExpect(jsonPath("$.data.stateFingerprint").value(fingerprint))
            .andExpect(jsonPath("$.data.normalizedSelection.windowStart").value(start.toString()))
            .andExpect(jsonPath("$.data.normalizedSelection.windowEndExclusive").value(end.toString()))
            .andExpect(jsonPath("$.data.normalizedSelection.expectedGroups[0].sourceOperation").value("GET_BID_PBLANC_LIST_INFO_CNSTWK"))
            .andExpect(jsonPath("$.data.normalizedSelection.expectedGroups[0].queryType").value("REGISTERED_AT"))
            .andExpect(jsonPath("$.data.selectedIntervals[0].kind").value("SELECTED"))
            .andExpect(jsonPath("$.data.acceptedIntervals[0].kind").value("ACCEPTED"))
            .andExpect(jsonPath("$.data.executableTargets[0].windowEndExclusive").value(end.toString()))
            .andExpect(jsonPath("$.data.excludedIntervals").isEmpty)
            .andExpect(jsonPath("$.data.conflictingIntervals").isEmpty)
            .andExpect(jsonPath("$.data.noAction").value(false))
            .andExpect(jsonPath("$.data.forceConfirmationRequired").value(false))
            .andExpect(jsonPath("$.data.operation").value("BID_NOTICE_LIST"))
            .andExpect(jsonPath("$.data.timeZone").value("Asia/Seoul"))
            .andExpect(jsonPath("$.data.pollAfterSeconds").hasJsonPath())
            .andExpect(jsonPath("$.data.pollAfterSeconds").value(nullValue()))
            .andExpect(jsonPath("$.data.actor").doesNotExist())
            .andExpect(jsonPath("$.data.requestId").doesNotExist())
        verify(previewUseCase).preview(NaraRangePreviewCommand(selection, NaraRangeRequestMode.MISSING_ONLY, 100))
        verifyNoInteractions(createUseCase, queryUseCase)
    }

    @Test
    @DisplayName("접수는 실제 인증된 service actor와 본문을 전달하고 문자열 요청 ID를 가진 202를 반환한다")
    fun create_validRequest_returnsAcceptedWithAuthenticatedActor() {
        doAnswer {
            assertThat(it.getArgument<NaraRangeCreateCommand>(0)).isEqualTo(createCommand())
            requestResult()
        }.`when`(createUseCase).create(anyCreateCommand())

        mvc
            .perform(postJson(basePath, createJson()))
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.requestId").isString)
            .andExpect(jsonPath("$.data.requestId").value(requestId.toString()))
            .andExpect(jsonPath("$.data.requestKey").value(requestKey))
            .andExpect(jsonPath("$.data.actor").value("internal-api"))
            .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
            .andExpect(jsonPath("$.data.terminal").value(false))
            .andExpect(jsonPath("$.data.pollAfterSeconds").value(5))
        verify(createUseCase).create(createCommand())
        verifyNoInteractions(previewUseCase, queryUseCase)
    }

    @Test
    @DisplayName("본문에 위조 actor를 넣어도 인증된 internal-api 주체만 접수 command에 사용한다")
    fun create_spoofedBodyActor_usesAuthenticatedServiceActor() {
        doAnswer {
            assertThat(it.getArgument<NaraRangeCreateCommand>(0).actor).isEqualTo("internal-api")
            requestResult()
        }.`when`(createUseCase).create(anyCreateCommand())
        val body = createJson().dropLast(1) + """, "actor":"forged-admin", "requestedBy":"forged-admin"}"""

        mvc
            .perform(postJson(basePath, body))
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.actor").value("internal-api"))
        verify(createUseCase).create(createCommand())
    }

    @Test
    @DisplayName("전체 인증으로 실행할 일이 없는 접수도 실제 요청 ID와 키를 가진 terminal 202다")
    fun create_noAction_returnsIdentifiedTerminalRequest() {
        val noActionSummary = NaraRangePlanSummary(86_400, 0, 86_400, 0, 1, 0, 1, 0, 0, false)
        doAnswer { requestResult().copy(status = NaraRangeRequestStatus.NO_ACTION, summary = noActionSummary, activeTargetCount = 0) }
            .`when`(createUseCase)
            .create(anyCreateCommand())

        mvc
            .perform(postJson(basePath, createJson()))
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.requestId").value(requestId.toString()))
            .andExpect(jsonPath("$.data.requestKey").value(requestKey))
            .andExpect(jsonPath("$.data.status").value("NO_ACTION"))
            .andExpect(jsonPath("$.data.activeTargetCount").value(0))
            .andExpect(jsonPath("$.data.terminal").value(true))
            .andExpect(jsonPath("$.data.summary.targetCount").value(0))
            .andExpect(jsonPath("$.data.pollAfterSeconds").hasJsonPath())
            .andExpect(jsonPath("$.data.pollAfterSeconds").value(nullValue()))
    }

    @ParameterizedTest
    @ValueSource(strings = ["preview", "create"])
    @DisplayName("중복 그룹은 Set으로 소실되기 전에 미리보기와 접수 모두 NRC001로 거절한다")
    fun submit_duplicateGroups_rejectsBeforeUseCase(endpoint: String) {
        val groups = "$groupJson,$groupJson"
        val path = if (endpoint == "preview") previewPath else basePath
        val body = if (endpoint == "preview") previewJson(groups) else createJson(groups = groups)

        mvc
            .perform(postJson(path, body))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("NRC001"))
        verifyNoInteractions(previewUseCase, createUseCase, queryUseCase)
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1001])
    @DisplayName("미리보기의 원천 페이지 크기 경계 위반은 서비스 전에 C001로 거절한다")
    fun preview_invalidPageSize_rejectsBeforeUseCase(pageSize: Int) {
        mvc
            .perform(postJson(previewPath, previewJson(pageSize = pageSize)))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
        verifyNoInteractions(previewUseCase, createUseCase, queryUseCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["not-a-uuid", "ABCDEF00-0000-4000-8000-000000000001", ""])
    @DisplayName("접수 키는 소문자 UUID 형식이어야 하며 잘못된 키로 접수하지 않는다")
    fun create_invalidRequestKey_rejectsBeforeUseCase(key: String) {
        mvc
            .perform(postJson(basePath, createJson(key = key)))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
        verifyNoInteractions(previewUseCase, createUseCase, queryUseCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["empty-groups", "unknown-group", "invalid-instant", "invalid-fingerprint", "blank-reason", "large-page"])
    @DisplayName("접수 본문의 중첩 제약과 바인딩 오류는 서비스에 도달하지 않는다")
    fun create_invalidBody_rejectsBeforeUseCase(invalidField: String) {
        val body =
            when (invalidField) {
                "empty-groups" -> createJson(groups = "")
                "unknown-group" -> createJson().replace("GET_BID_PBLANC_LIST_INFO_CNSTWK", "UNKNOWN")
                "invalid-instant" -> createJson().replace(start.toString(), "not-an-instant")
                "invalid-fingerprint" -> createJson().replace(fingerprint, "not-a-digest")
                "blank-reason" -> createJson().replace("운영 누락 확인", " ")
                "large-page" -> createJson().replace("\"pageSize\":100", "\"pageSize\":1001")
                else -> error("정의하지 않은 잘못된 입력 fixture")
            }
        mvc
            .perform(postJson(basePath, body))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
        verifyNoInteractions(previewUseCase, createUseCase, queryUseCase)
    }

    @Test
    @DisplayName("범위 의미 오류는 application에 원래 경계를 전달하고 반환된 NRC001을 유지한다")
    fun preview_applicationRejectsReversedRange_preservesRangeAndError() {
        doAnswer {
            val command = it.getArgument<NaraRangePreviewCommand>(0)
            assertThat(command.selection.windowStart).isEqualTo(end)
            assertThat(command.selection.windowEndExclusive).isEqualTo(start)
            throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }.`when`(previewUseCase).preview(anyPreviewCommand())

        mvc
            .perform(postJson(previewPath, previewJson(windowStart = end, windowEndExclusive = start)))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("NRC001"))
        verify(previewUseCase).preview(
            NaraRangePreviewCommand(selection.copy(windowStart = end, windowEndExclusive = start), NaraRangeRequestMode.MISSING_ONLY, 100),
        )
        verifyNoInteractions(createUseCase, queryUseCase)
    }

    @ParameterizedTest
    @EnumSource(
        value = NaraRangeCollectionErrorCode::class,
        names = [
            "LIMIT_EXCEEDED", "DISABLED", "PREVIEW_EXPIRED", "STALE_PLAN", "REQUEST_KEY_CONFLICT",
            "NO_EXECUTABLE_TARGETS", "RATE_LIMITED", "INVALID_HISTORY",
        ],
    )
    @DisplayName("접수 정책 오류의 HTTP 상태와 공개 NRC 코드를 공통 실패 봉투에 보존한다")
    fun create_applicationRejection_preservesPublicError(errorCode: NaraRangeCollectionErrorCode) {
        doAnswer { throw MateException(errorCode) }.`when`(createUseCase).create(anyCreateCommand())

        mvc
            .perform(postJson(basePath, createJson()))
            .andExpect(status().`is`(errorCode.httpStatus.value()))
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value(errorCode.code))
            .andExpect(jsonPath("$.message").isNotEmpty)
            .andExpect(jsonPath("$.data").doesNotExist())
    }

    @Test
    @DisplayName("요청 목록은 지정한 페이지와 전체 건수를 보존한다")
    fun list_explicitPage_returnsRequestPagination() {
        doAnswer {
            assertThat(it.getArgument<NaraRangePageQuery>(0)).isEqualTo(NaraRangePageQuery(2, 3))
            NaraRangePageResult(listOf(requestResult()), 2, 3, 7)
        }.`when`(queryUseCase).list(anyPageQuery())

        mvc
            .perform(authenticated(get(basePath).param("page", "2").param("size", "3")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].requestId").value(requestId.toString()))
            .andExpect(jsonPath("$.data.page").value(2))
            .andExpect(jsonPath("$.data.size").value(3))
            .andExpect(jsonPath("$.data.totalElements").value(7))
            .andExpect(jsonPath("$.data.totalPages").value(3))
        verify(queryUseCase).list(NaraRangePageQuery(2, 3))
        verifyNoMoreInteractions(queryUseCase)
    }

    @Test
    @DisplayName("목록의 페이지 기본값은 0과 20이며 빈 페이지를 미발견 오류로 바꾸지 않는다")
    fun list_defaultPageAndNoRows_returnsEmptySuccess() {
        doAnswer { NaraRangePageResult<NaraRangeRequestResult>(emptyList(), 0, 20, 0) }
            .`when`(queryUseCase)
            .list(anyPageQuery())

        mvc
            .perform(authenticated(get(basePath)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items").isEmpty)
            .andExpect(jsonPath("$.data.totalPages").value(0))
        verify(queryUseCase).list(NaraRangePageQuery(0, 20))
    }

    @Test
    @DisplayName("상세의 target와 interval 페이지는 독립이며 QUEUED에 가짜 attempt나 run을 만들지 않는다")
    fun find_independentPages_returnsQueuedTargetWithoutAttempt() {
        val query = NaraRangeDetailQuery(requestId, NaraRangePageQuery(1, 2), NaraRangePageQuery(1, 1))
        val fullWindow = NaraCoverageInterval(start, start.plusSeconds(3L * 86400))
        val lastDay = NaraCoverageInterval(start.plusSeconds(2L * 86400), fullWindow.endExclusive)
        val fullSummary = NaraRangePlanSummary(259_200, 259_200, 0, 0, 1, 1, 0, 0, 3, true)
        val target =
            NaraRangeTargetResult(
                targetId,
                lastDay,
                setOf(group),
                NaraRangeTargetStatus.QUEUED,
                previewedAt.plusSeconds(1 + 7L * 86400),
            )
        doAnswer {
            assertThat(it.getArgument<NaraRangeDetailQuery>(0)).isEqualTo(query)
            NaraRangeRequestDetailResult(
                requestResult().copy(selection = selection.copy(windowEndExclusive = fullWindow.endExclusive), summary = fullSummary),
                NaraRangePageResult(listOf(target), 1, 2, 3),
                NaraRangePageResult(listOf(NaraRangePlannedInterval(group, fullWindow, NaraRangeIntervalKind.ACCEPTED)), 1, 1, 2),
            )
        }.`when`(queryUseCase).find(anyDetailQuery())

        mvc
            .perform(
                authenticated(
                    get("$basePath/$requestId")
                        .param("targetPage", "1")
                        .param("targetSize", "2")
                        .param("intervalPage", "1")
                        .param("intervalSize", "1"),
                ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.request.requestId").value(requestId.toString()))
            .andExpect(jsonPath("$.data.targets.page").value(1))
            .andExpect(jsonPath("$.data.targets.size").value(2))
            .andExpect(jsonPath("$.data.targets.totalElements").value(3))
            .andExpect(jsonPath("$.data.targets.totalPages").value(2))
            .andExpect(jsonPath("$.data.intervals.page").value(1))
            .andExpect(jsonPath("$.data.intervals.size").value(1))
            .andExpect(jsonPath("$.data.intervals.totalElements").value(2))
            .andExpect(jsonPath("$.data.intervals.totalPages").value(2))
            .andExpect(jsonPath("$.data.request.summary.targetCount").value(3))
            .andExpect(jsonPath("$.data.targets.items[0].targetId").isString)
            .andExpect(jsonPath("$.data.targets.items[0].targetId").value(targetId.toString()))
            .andExpect(jsonPath("$.data.targets.items[0].status").value("QUEUED"))
            .andExpect(jsonPath("$.data.targets.items[0].terminal").value(false))
            .andExpect(jsonPath("$.data.targets.items[0].attemptId").hasJsonPath())
            .andExpect(jsonPath("$.data.targets.items[0].attemptId").value(nullValue()))
            .andExpect(jsonPath("$.data.targets.items[0].runId").hasJsonPath())
            .andExpect(jsonPath("$.data.targets.items[0].runId").value(nullValue()))
        verify(queryUseCase).find(query)
        verifyNoMoreInteractions(queryUseCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["QUEUED", "RUNNING"])
    fun find_actualAttemptAndRunPreserveJsonTypes(targetStatus: String) {
        val attemptId = 9007199254740993L
        val runId = if (targetStatus == "RUNNING") 42L else null
        val target =
            NaraRangeTargetResult(
                targetId,
                NaraCoverageInterval(start, end),
                setOf(group),
                NaraRangeTargetStatus.valueOf(targetStatus),
                previewedAt.plusSeconds(7L * 86400),
                attemptId,
                runId,
            )
        doAnswer {
            NaraRangeRequestDetailResult(
                requestResult(),
                NaraRangePageResult(listOf(target), 0, 100, 1),
                NaraRangePageResult(
                    listOf(
                        NaraRangePlannedInterval(group, NaraCoverageInterval(start, end), NaraRangeIntervalKind.SELECTED),
                        NaraRangePlannedInterval(group, NaraCoverageInterval(start, end), NaraRangeIntervalKind.ACCEPTED),
                    ),
                    0,
                    100,
                    2,
                ),
            )
        }.`when`(queryUseCase).find(anyDetailQuery())
        val result =
            mvc
                .perform(authenticated(get("$basePath/$requestId")))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.targets.items[0].status").value(targetStatus))
                .andExpect(jsonPath("$.data.targets.items[0].attemptId").isString)
                .andExpect(jsonPath("$.data.targets.items[0].attemptId").value(attemptId.toString()))
                .andExpect(jsonPath("$.data.targets.items[0].runId").hasJsonPath())
                .andExpect(jsonPath("$.data.targets.items[0].terminal").value(false))
        if (runId == null) {
            result.andExpect(jsonPath("$.data.targets.items[0].runId").value(nullValue()))
        } else {
            result
                .andExpect(
                    jsonPath("$.data.targets.items[0].runId").isNumber,
                ).andExpect(jsonPath("$.data.targets.items[0].runId").value(42))
        }
    }

    @Test
    @DisplayName("by-key URI는 숫자 ID 조회와 구별되어 최초 UUID의 저장 결과를 복원한다")
    fun findByKey_knownKey_returnsOriginalRequest() {
        doAnswer { requestResult() }.`when`(queryUseCase).findByKey(requestKey)

        mvc
            .perform(authenticated(get("$basePath/by-key/$requestKey")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.requestId").value(requestId.toString()))
            .andExpect(jsonPath("$.data.requestKey").value(requestKey))
        verify(queryUseCase).findByKey(requestKey)
        verifyNoMoreInteractions(queryUseCase)
        verifyNoInteractions(previewUseCase, createUseCase)
    }

    @Test
    fun findByKey_acceptedWithNoActiveTargetsIsTerminalWithoutClaimingSuccess() {
        doAnswer { requestResult().copy(activeTargetCount = 0) }.`when`(queryUseCase).findByKey(requestKey)
        mvc
            .perform(authenticated(get("$basePath/by-key/$requestKey")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
            .andExpect(jsonPath("$.data.activeTargetCount").value(0))
            .andExpect(jsonPath("$.data.terminal").value(true))
            .andExpect(jsonPath("$.data.pollAfterSeconds").hasJsonPath())
            .andExpect(jsonPath("$.data.pollAfterSeconds").value(org.hamcrest.Matchers.nullValue()))
    }

    @Test
    @DisplayName("by-key의 404는 커밋된 접수 미발견이며 최초 전송 실패 확정이라는 의미를 추가하지 않는다")
    fun findByKey_uncommittedOrMissingRequest_returnsNotFoundWithoutCreating() {
        doAnswer { throw MateException(NaraRangeCollectionErrorCode.NOT_FOUND) }
            .`when`(queryUseCase)
            .findByKey(requestKey)

        mvc
            .perform(authenticated(get("$basePath/by-key/$requestKey")))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("NRC009"))
            .andExpect(jsonPath("$.message").value("커밋된 범위 수집 요청을 찾을 수 없습니다. 전송 중인 최초 접수의 실패 확정을 뜻하지 않습니다."))
            .andExpect(jsonPath("$.data").doesNotExist())
        verify(queryUseCase).findByKey(requestKey)
        verifyNoInteractions(previewUseCase, createUseCase)
    }

    @Test
    @DisplayName("숫자 ID의 상세 미발견도 목록의 빈 페이지와 달리 NRC009를 반환한다")
    fun find_missingRequest_returnsNotFound() {
        doAnswer { throw MateException(NaraRangeCollectionErrorCode.NOT_FOUND) }
            .`when`(queryUseCase)
            .find(anyDetailQuery())

        mvc
            .perform(authenticated(get("$basePath/$requestId")))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("NRC009"))
        verify(queryUseCase).find(NaraRangeDetailQuery(requestId))
    }

    @ParameterizedTest
    @ValueSource(strings = ["not-a-number", "9223372036854775808"])
    @DisplayName("상세 ID 바인딩 실패와 Long overflow는 서비스 전에 C001로 거절한다")
    fun find_invalidIdBinding_rejectsBeforeUseCase(id: String) {
        mvc
            .perform(authenticated(get("$basePath/$id")))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
        verifyNoInteractions(previewUseCase, createUseCase, queryUseCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "Bearer invalid-test-only"])
    @DisplayName("자격 증명 누락과 잘못된 토큰은 모든 범위 HTTP 경로에서 401로 차단한다")
    fun endpoints_missingOrInvalidCredentials_neverReachUseCases(authorization: String) {
        val requests =
            listOf(
                post(previewPath).contentType(MediaType.APPLICATION_JSON).content(previewJson()),
                post(basePath).contentType(MediaType.APPLICATION_JSON).content(createJson()),
                get(basePath),
                get("$basePath/$requestId"),
                get("$basePath/by-key/$requestKey"),
            )
        requests.forEach { request ->
            if (authorization.isNotEmpty()) request.header("Authorization", authorization)
            mvc.perform(request).andExpect(status().isUnauthorized)
        }
        verifyNoInteractions(previewUseCase, createUseCase, queryUseCase)
    }

    private fun authenticated(request: MockHttpServletRequestBuilder): MockHttpServletRequestBuilder =
        request.header("Authorization", "Bearer mat225-range-test-only")

    private fun postJson(
        path: String,
        body: String,
    ): MockHttpServletRequestBuilder = authenticated(post(path).contentType(MediaType.APPLICATION_JSON).content(body))

    private fun selectionJson(
        groups: String,
        windowStart: Instant = start,
        windowEndExclusive: Instant = end,
    ): String = """{"windowStart":"$windowStart","windowEndExclusive":"$windowEndExclusive","expectedGroups":[$groups]}"""

    private fun previewJson(
        groups: String = groupJson,
        pageSize: Int = 100,
        windowStart: Instant = start,
        windowEndExclusive: Instant = end,
    ): String = """{"selection":${selectionJson(groups, windowStart, windowEndExclusive)},"mode":"MISSING_ONLY","pageSize":$pageSize}"""

    private fun createJson(
        key: String = requestKey,
        groups: String = groupJson,
    ): String =
        """{"requestKey":"$key","selection":${selectionJson(
            groups,
        )},"mode":"MISSING_ONLY","pageSize":100,"reason":"운영 누락 확인","forceConfirmed":false,"preview":{"previewedAt":"$previewedAt","stateFingerprint":"$fingerprint"}}"""

    private fun createCommand(): NaraRangeCreateCommand =
        NaraRangeCreateCommand(
            requestKey,
            selection,
            NaraRangeRequestMode.MISSING_ONLY,
            100,
            "운영 누락 확인",
            false,
            NaraRangePreviewConfirmation(previewedAt, fingerprint),
            "internal-api",
        )

    private fun requestResult(): NaraRangeRequestResult =
        NaraRangeRequestResult(
            requestId,
            requestKey,
            NaraRangeRequestStatus.ACCEPTED,
            previewedAt.plusSeconds(1),
            "internal-api",
            selection,
            NaraRangeRequestMode.MISSING_ONLY,
            100,
            "운영 누락 확인",
            false,
            summary,
        )

    private fun previewResult(): NaraRangePreviewResult =
        NaraRangePreviewResult(
            previewedAt,
            previewedAt.plusSeconds(120),
            NaraRangeRequestPlan(
                selection,
                NaraRangeRequestMode.MISSING_ONLY,
                100,
                listOf(
                    NaraRangePlannedInterval(group, window, NaraRangeIntervalKind.SELECTED),
                    NaraRangePlannedInterval(group, window, NaraRangeIntervalKind.ACCEPTED),
                ),
                listOf(NaraRangePlannedTarget(window, setOf(group))),
                summary,
                fingerprint,
                false,
            ),
        )

    private fun anyPreviewCommand(): NaraRangePreviewCommand =
        any(NaraRangePreviewCommand::class.java) ?: NaraRangePreviewCommand(selection, NaraRangeRequestMode.MISSING_ONLY, 100)

    private fun anyCreateCommand(): NaraRangeCreateCommand = any(NaraRangeCreateCommand::class.java) ?: createCommand()

    private fun anyPageQuery(): NaraRangePageQuery = any(NaraRangePageQuery::class.java) ?: NaraRangePageQuery()

    private fun anyDetailQuery(): NaraRangeDetailQuery = any(NaraRangeDetailQuery::class.java) ?: NaraRangeDetailQuery(requestId)
}
