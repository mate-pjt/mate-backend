package kr.co.mate.mate_api.application.service.bid.restriction

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import org.springframework.stereotype.Component
import java.time.Instant

/** 정상 수집 결과와 최근 수집 진단을 서로 독립적인 시각 기준으로 선택한다. DB 조회나 원문 파싱은 하지 않는다. */
@Component
class BidNoticeRestrictionObservationPolicy {
    /**
     * 검증된 공고별 응답을 조회 묶음으로 합친 뒤 마지막 정상 게시와 최근 진단의 변경분만 고른다.
     *
     * @param input reader가 파싱·정규화·실패 귀속을 검증한 응답과 이미 저장된 두 종류의 관측 기준
     * @return 실제로 갱신할 정상 결과와 진단. 빈 map은 해당 경로에 변경이 없다는 뜻이며 서로 독립적이다.
     * @throws IllegalArgumentException 공고 범위, 원문 식별자, 단건 요청 대상 또는 상태 계약이 서로 다른 경우
     */
    fun select(input: BidNoticeRestrictionObservationInput): BidNoticeRestrictionObservationSelection {
        validate(input)
        // 한 공고의 응답만 합쳐 다른 공고의 늦은 페이지가 정상 관측 시각을 밀어 올리지 않게 한다.
        val observationsByNotice =
            input.responses
                .flatMap { response ->
                    response.outcomesByNoticeId.map { (noticeId, status) ->
                        noticeId to NoticeResponse(response, status)
                    }
                }.groupBy({ it.first }, { it.second })
        val successes = mutableMapOf<Long, BidNoticeRestrictionSuccessfulObservation>()
        val diagnostics = mutableMapOf<Long, BidNoticeRestrictionDiagnosticObservation>()
        val operationOutcomes = mutableMapOf<Long, BidNoticeEnrichmentStatus>()
        val unassignedFailure = input.unassignedFailureKeys.maxOrNull()
        input.runNoticeIds.sorted().forEach { noticeId ->
            val groups =
                observationsByNotice[noticeId]
                    .orEmpty()
                    .groupBy {
                        // 페이지 번호가 없는 과거 응답은 전체 응답 후보로 취급하며 페이지 조각으로 추정해 합치지 않는다.
                        GroupIdentity(
                            it.response.group,
                            if (it.response.pageNo == null) {
                                it.response.key.sourcePayloadId
                            } else {
                                null
                            },
                        )
                    }.values
                    .map { selectGroup(it, input.collectionRunId) }
            val success =
                groups
                    .mapNotNull(GroupSelection::success)
                    .filter { unassignedFailure == null || it.outcome == BidNoticeEnrichmentStatus.HAS_ROWS }
                    .maxByOrNull { it.key }
            val diagnostic =
                if (unassignedFailure != null) {
                    selectUnassignedFailureDiagnostic(
                        success,
                        observationsByNotice[noticeId].orEmpty(),
                        unassignedFailure,
                        input.collectionRunId,
                    )
                } else {
                    groups.map(GroupSelection::diagnostic).maxByOrNull { it.key }
                        ?: BidNoticeRestrictionDiagnosticObservation(
                            BidNoticeEnrichmentStatus.UNKNOWN,
                            BidNoticeRestrictionDiagnosticKey(
                                input.runStartedAt,
                                BidNoticeRestrictionObservationKind.RUN_STARTED,
                                null,
                                input.collectionRunId,
                            ),
                        )
                }
            operationOutcomes[noticeId] = success?.outcome ?: diagnostic.status
            // 실패와 미응답은 정상 게시 watermark를 전진시키지 않는다. 같은 key 재처리도 저장하지 않는다.
            if (success != null && (input.publishedKeys[noticeId]?.let { success.key > it } != false)) {
                successes[noticeId] = success
            }
            if (input.diagnosticKeys[noticeId]?.let { diagnostic.key > it } != false) {
                diagnostics[noticeId] = diagnostic
            }
        }
        return BidNoticeRestrictionObservationSelection(successes, diagnostics, operationOutcomes)
    }

    /**
     * 미귀속 실패가 있으면 행 없는 공고의 부재·미응답 대신 실제 실패 시각을 기록한다.
     * 정상 행이 있으면 정상 게시를 허용하고 실제 정상·실패 시각 중 최신 진단을 남긴다.
     * 같은 원문의 부분 성공과 미귀속 실패가 겹칠 때는 기존 정상 행 우선순위를 유지한다.
     */
    private fun selectUnassignedFailureDiagnostic(
        success: BidNoticeRestrictionSuccessfulObservation?,
        responses: List<NoticeResponse>,
        unassignedFailure: BidNoticeRestrictionObservationKey,
        collectionRunId: Long,
    ): BidNoticeRestrictionDiagnosticObservation {
        val failures = responses.filter { it.status == BidNoticeEnrichmentStatus.FETCH_FAILED }.map { it.response.key } + unassignedFailure
        val latestFailure = failures.maxOrNull()!!
        if (success == null) return fetchedDiagnostic(BidNoticeEnrichmentStatus.FETCH_FAILED, latestFailure, collectionRunId)
        return if (success.key >= latestFailure) {
            fetchedDiagnostic(BidNoticeEnrichmentStatus.HAS_ROWS, success.key, collectionRunId)
        } else {
            fetchedDiagnostic(BidNoticeEnrichmentStatus.FETCH_FAILED, latestFailure, collectionRunId)
        }
    }

    /** 진단 상태를 실제로 관측한 원문의 시각·ID와 묶으며 완료 시각이나 다른 응답 시각으로 치환하지 않는다. */
    private fun fetchedDiagnostic(
        status: BidNoticeEnrichmentStatus,
        key: BidNoticeRestrictionObservationKey,
        collectionRunId: Long,
    ): BidNoticeRestrictionDiagnosticObservation =
        BidNoticeRestrictionDiagnosticObservation(
            status,
            BidNoticeRestrictionDiagnosticKey(
                key.observedAt,
                BidNoticeRestrictionObservationKind.FETCHED,
                key.sourcePayloadId,
                collectionRunId,
            ),
        )

    /** 같은 논리 조회의 페이지는 정상 행 우선으로 합치되, 비정상 근거로 부재를 만들어 내지 않는다. */
    private fun selectGroup(
        responses: List<NoticeResponse>,
        collectionRunId: Long,
    ): GroupSelection {
        val pages =
            responses.groupBy {
                PageIdentity(
                    it.response.pageNo,
                    if (it.response.pageNo ==
                        null
                    ) {
                        it.response.key.sourcePayloadId
                    } else {
                        null
                    },
                )
            }
        val normalPages =
            pages.values.mapNotNull { page ->
                page
                    .filter { it.status == BidNoticeEnrichmentStatus.HAS_ROWS || it.status == BidNoticeEnrichmentStatus.NO_ROWS }
                    .maxByOrNull { it.response.key }
            }
        val rows = normalPages.filter { it.status == BidNoticeEnrichmentStatus.HAS_ROWS }
        // 같은 페이지의 실패 이력은 정상 회복을 막지 않고, 정상 응답이 없는 페이지만 부재 확정을 막는다.
        val unresolvedPages =
            pages.values.filter { page ->
                page.none {
                    it.status == BidNoticeEnrichmentStatus.HAS_ROWS ||
                        it.status == BidNoticeEnrichmentStatus.NO_ROWS
                }
            }
        val hasFailure = unresolvedPages.flatten().any { it.status == BidNoticeEnrichmentStatus.FETCH_FAILED }
        val hasUnknown = unresolvedPages.flatten().any { it.status == BidNoticeEnrichmentStatus.UNKNOWN } || hasPageGap(pages.keys)
        val success =
            when {
                rows.isNotEmpty() -> successfulObservation(BidNoticeEnrichmentStatus.HAS_ROWS, rows)
                hasFailure || hasUnknown -> null
                normalPages.isNotEmpty() -> successfulObservation(BidNoticeEnrichmentStatus.NO_ROWS, normalPages)
                else -> null
            }
        val latest = responses.maxBy { it.response.key }
        // 마지막 빈 페이지는 앞 페이지의 행을 지우지 않는다. 늦은 실패·미확정 응답은 진단에 그대로 남긴다.
        val diagnosticStatus =
            if (latest.status != BidNoticeEnrichmentStatus.NO_ROWS) {
                latest.status
            } else {
                success?.outcome ?: if (hasFailure) BidNoticeEnrichmentStatus.FETCH_FAILED else BidNoticeEnrichmentStatus.UNKNOWN
            }
        return GroupSelection(
            success,
            BidNoticeRestrictionDiagnosticObservation(
                diagnosticStatus,
                BidNoticeRestrictionDiagnosticKey(
                    latest.response.key.observedAt,
                    BidNoticeRestrictionObservationKind.FETCHED,
                    latest.response.key.sourcePayloadId,
                    collectionRunId,
                ),
            ),
        )
    }

    /** 번호가 있는 묶음은 1페이지부터 연속된 근거가 있어야 부재를 확정한다. 큰 페이지 번호로 범위를 생성하지 않는다. */
    private fun hasPageGap(pages: Set<PageIdentity>): Boolean {
        val numbered = pages.mapNotNull(PageIdentity::pageNo).distinct().sorted()
        if (numbered.isEmpty()) return false
        return numbered.first() != 1 || numbered.zipWithNext().any { (previous, next) -> next.toLong() != previous.toLong() + 1 }
    }

    /** HAS는 실제 행이 있던 원문 시각만, NO_ROWS는 정상 묶음의 마지막 원문 시각을 보존한다. */
    private fun successfulObservation(
        outcome: BidNoticeEnrichmentStatus,
        sources: List<NoticeResponse>,
    ): BidNoticeRestrictionSuccessfulObservation =
        BidNoticeRestrictionSuccessfulObservation(
            outcome,
            sources.maxOf {
                it.response.key
            },
            sources.map { it.response.key.sourcePayloadId }.toSet(),
        )

    /** reader 계약을 검증하며 미지정 공고·중복 원문·대기 상태를 정상 빈 응답으로 해석하지 않는다. */
    private fun validate(input: BidNoticeRestrictionObservationInput) {
        require(input.collectionRunId > 0 && input.runNoticeIds.all { it > 0 }) { "실행과 공고 ID는 양수여야 합니다." }
        require(input.publishedKeys.keys.all { it in input.runNoticeIds } && input.diagnosticKeys.keys.all { it in input.runNoticeIds }) {
            "저장된 관측 기준은 이번 실행 공고에 속해야 합니다."
        }
        require(
            input.responses
                .map { it.key.sourcePayloadId }
                .distinct()
                .size == input.responses.size,
        ) { "같은 원문을 중복 전달할 수 없습니다." }
        require(
            input.unassignedFailureKeys
                .map { it.sourcePayloadId }
                .distinct()
                .size == input.unassignedFailureKeys.size,
        ) {
            "미귀속 실패 원문은 한 번만 전달해야 합니다."
        }
        val responseKeys = input.responses.associate { it.key.sourcePayloadId to it.key }
        require(input.unassignedFailureKeys.all { responseKeys[it.sourcePayloadId]?.let { key -> key == it } != false }) {
            "부분 성공과 미귀속 실패가 같은 원문이면 관측 시각도 같아야 합니다."
        }
        input.responses.forEach { response ->
            require(response.outcomesByNoticeId.keys.all { it in input.runNoticeIds }) { "응답 공고는 이번 실행 공고에 속해야 합니다." }
            require(response.outcomesByNoticeId.values.all { it in OBSERVED_STATUSES }) { "종료 근거가 아닌 상태를 응답으로 전달할 수 없습니다." }
            if (response.group.scope == BidNoticeRestrictionQueryScope.BID_NOTICE) {
                require(response.group.bidNoticeId in input.runNoticeIds) { "단건 요청 공고가 실행 범위 밖입니다." }
                require(response.outcomesByNoticeId.keys == setOf(response.group.bidNoticeId)) { "단건 응답은 요청한 공고의 판단을 명시해야 합니다." }
            }
        }
    }

    private data class NoticeResponse(
        val response: BidNoticeRestrictionResponseObservation,
        val status: BidNoticeEnrichmentStatus,
    )

    private data class GroupIdentity(
        val query: BidNoticeRestrictionQueryGroup,
        val singleSourcePayloadId: Long?,
    )

    private data class PageIdentity(
        val pageNo: Int?,
        val unpagedSourcePayloadId: Long?,
    )

    private data class GroupSelection(
        val success: BidNoticeRestrictionSuccessfulObservation?,
        val diagnostic: BidNoticeRestrictionDiagnosticObservation,
    )

    private companion object {
        private val OBSERVED_STATUSES =
            setOf(
                BidNoticeEnrichmentStatus.HAS_ROWS,
                BidNoticeEnrichmentStatus.NO_ROWS,
                BidNoticeEnrichmentStatus.FETCH_FAILED,
                BidNoticeEnrichmentStatus.UNKNOWN,
            )
    }
}

/** 실제 응답 수집 시각과 동률 해소용 원문 ID. 처리·게시 시각이나 조회 기간은 포함하지 않는다. */
data class BidNoticeRestrictionObservationKey(
    val observedAt: Instant,
    val sourcePayloadId: Long,
) : Comparable<BidNoticeRestrictionObservationKey> {
    init {
        require(sourcePayloadId > 0) { "정상 관측 원문 ID는 양수여야 합니다." }
    }

    /**
     * @param other 비교할 정상 응답의 관측 기준
     * @return 실제 수집 시각, 같은 시각이면 원문 ID 순서. 0은 같은 관측이므로 재게시하지 않는다.
     */
    override fun compareTo(other: BidNoticeRestrictionObservationKey): Int =
        compareValuesBy(this, other, { it.observedAt }, { it.sourcePayloadId })
}

/** 실제 응답 진단과 응답이 없었던 실행의 시작 시각을 구분한다. */
enum class BidNoticeRestrictionObservationKind { RUN_STARTED, FETCHED }

/** 단건과 기간 조회는 정상 빈 응답을 적용할 대상과 페이지 묶음이 다르다. */
enum class BidNoticeRestrictionQueryScope { BID_NOTICE, WINDOW }

/** 조회 의미가 다른 페이지를 섞지 않기 위한 값. 없는 과거 metadata는 null 그대로 보존한다. */
data class BidNoticeRestrictionQueryGroup(
    val scope: BidNoticeRestrictionQueryScope,
    val businessType: String?,
    val queryType: String?,
    val bidNoticeId: Long?,
    val windowStart: Instant?,
    val windowEnd: Instant?,
    val pageSize: Int?,
) {
    init {
        require((scope == BidNoticeRestrictionQueryScope.BID_NOTICE) == (bidNoticeId != null)) { "단건 조회에만 대상 공고 ID가 필요합니다." }
        require(bidNoticeId == null || bidNoticeId > 0) { "단건 공고 ID는 양수여야 합니다." }
        require(pageSize == null || pageSize > 0) { "페이지 크기는 양수여야 합니다." }
        require((windowStart == null) == (windowEnd == null)) { "조회 기간은 시작과 끝을 함께 지정해야 합니다." }
        require(windowStart == null || !windowEnd!!.isBefore(windowStart)) { "조회 종료가 시작보다 빠를 수 없습니다." }
    }
}

/** reader가 source/job/정규화 결과를 검증한 공고별 응답. NO_ROWS는 실제 정상 부재이며 실패·미완성을 뜻하지 않는다. */
data class BidNoticeRestrictionResponseObservation(
    val key: BidNoticeRestrictionObservationKey,
    val group: BidNoticeRestrictionQueryGroup,
    val pageNo: Int?,
    val outcomesByNoticeId: Map<Long, BidNoticeEnrichmentStatus>,
) {
    init {
        require(pageNo == null || pageNo > 0) { "페이지 번호는 양수여야 합니다." }
    }
}

/** 최근 시도 진단의 관측 기준. 미응답에는 원문 ID 대신 실행 시작 시각과 실행 ID를 사용한다. */
data class BidNoticeRestrictionDiagnosticKey(
    val observedAt: Instant,
    val kind: BidNoticeRestrictionObservationKind,
    val sourcePayloadId: Long?,
    val collectionRunId: Long,
) : Comparable<BidNoticeRestrictionDiagnosticKey> {
    init {
        require(collectionRunId > 0) { "진단 실행 ID는 양수여야 합니다." }
        require((kind == BidNoticeRestrictionObservationKind.FETCHED) == (sourcePayloadId != null)) { "응답 진단에만 원문 ID가 필요합니다." }
        require(sourcePayloadId == null || sourcePayloadId > 0) { "진단 원문 ID는 양수여야 합니다." }
    }

    /**
     * @param other 기존에 저장되었거나 함께 비교할 최근 시도 진단의 관측 기준
     * @return 관측 시각 순서. 같은 시각에는 실제 응답이 미응답보다 우선하며 그 뒤 원문·실행 ID로 동률을 푼다.
     */
    override fun compareTo(other: BidNoticeRestrictionDiagnosticKey): Int =
        compareValuesBy(this, other, { it.observedAt }, { it.kind.ordinal }, {
            it.sourcePayloadId
                ?: 0
        }, { it.collectionRunId })
}

/** 이번 실행에서 검증한 관측과 현재 게시·진단 기준. 기준 map에 없는 과거 게시 결과는 신규 정상 결과로 교체 가능하다. */
data class BidNoticeRestrictionObservationInput(
    val collectionRunId: Long,
    val runStartedAt: Instant,
    val runNoticeIds: Set<Long>,
    val responses: List<BidNoticeRestrictionResponseObservation>,
    val publishedKeys: Map<Long, BidNoticeRestrictionObservationKey> = emptyMap(),
    val diagnosticKeys: Map<Long, BidNoticeRestrictionDiagnosticKey> = emptyMap(),
    /** reader가 terminal 실패를 검증했지만 특정 공고에 귀속하지 못한 실제 원문 관측. 조회 scope로 위장하지 않는다. */
    val unassignedFailureKeys: List<BidNoticeRestrictionObservationKey> = emptyList(),
)

/** 게시할 정상 집합과 그 근거. HAS 원문 집합은 실제 행을 조립할 대상이며 NO_ROWS는 부재를 확인한 정상 원문 집합이다. */
data class BidNoticeRestrictionSuccessfulObservation(
    val outcome: BidNoticeEnrichmentStatus,
    val key: BidNoticeRestrictionObservationKey,
    val sourcePayloadIds: Set<Long>,
)

/** 게시 성공과 독립적으로 기록할 최근 수집 시도의 상태다. */
data class BidNoticeRestrictionDiagnosticObservation(
    val status: BidNoticeEnrichmentStatus,
    val key: BidNoticeRestrictionDiagnosticKey,
)

/** 각각 저장할 변경분. 한 map에 공고가 없다는 것은 다른 map의 갱신을 금지하지 않는다. */
data class BidNoticeRestrictionObservationSelection(
    val successesByNoticeId: Map<Long, BidNoticeRestrictionSuccessfulObservation>,
    val diagnosticsByNoticeId: Map<Long, BidNoticeRestrictionDiagnosticObservation>,
    /** 저장된 시각에 의해 제외하기 전 이번 실행의 정상 결과 또는 실패·미응답. 실제 원문 실패 건수는 별도 유지한다. */
    val operationOutcomesByNoticeId: Map<Long, BidNoticeEnrichmentStatus>,
)
