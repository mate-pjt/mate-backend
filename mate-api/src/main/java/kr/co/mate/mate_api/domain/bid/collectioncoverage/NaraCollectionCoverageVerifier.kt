package kr.co.mate.mate_api.domain.bid.collectioncoverage

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

/** 관측한 페이지 집합의 완전성과 정상 저장을 판단한다. 공급기관의 영구 무누락 snapshot을 보증하지 않는다. */
class NaraCollectionCoverageVerifier {
    /**
     * 예상한 모든 group을 같은 실행의 증거와 비교한다. 등록·변경 group 사이의 같은 공고는 정상이다.
     * @param plan 생성 시 고정한 조회 계획. null은 기존 클라이언트의 실행이다.
     * @param pages 해당 실행의 현재 원문·Job 증거만 전달한다.
     * @param limitExceeded 저장 증거가 안전한 조회 한도를 넘어 구체 페이지를 읽지 않았는지 나타낸다.
     * @return 누락은 PENDING, 바뀌지 않는 잘못된 원문/실패 Job은 INVALID, 둘 다 충족하면 VERIFIED다.
     */
    fun verify(
        plan: NaraCollectionCoveragePlan?,
        pages: List<NaraCollectionCoveragePageEvidence>,
        limitExceeded: Boolean = false,
    ): NaraCollectionCoverageAssessment {
        if (plan == null) {
            return NaraCollectionCoverageAssessment(
                NaraCollectionCoverageStatus.LEGACY_UNVERIFIED,
                NaraCollectionCoverageCheck.UNKNOWN,
                NaraCollectionCoverageCheck.UNKNOWN,
                emptyList(),
            )
        }
        if (limitExceeded) {
            return NaraCollectionCoverageAssessment(
                NaraCollectionCoverageStatus.INVALID,
                NaraCollectionCoverageCheck.INVALID,
                NaraCollectionCoverageCheck.UNKNOWN,
                emptyList(),
                NaraCollectionCoverageReason.PAGE_LIMIT_EXCEEDED,
            )
        }
        val groups =
            plan.expectedGroups
                .sortedWith(compareBy({ it.sourceOperation.name }, { it.queryType.name }))
                .map { group -> verifyGroup(plan, group, pages.filter { it.group == group }) }
        val unexpected = pages.any { it.group !in plan.expectedGroups }
        val proof = if (unexpected) NaraCollectionCoverageCheck.INVALID else combine(groups.map { it.queryProof })
        val normalization = combine(groups.map { it.normalization })
        val status =
            when {
                proof == NaraCollectionCoverageCheck.INVALID || normalization == NaraCollectionCoverageCheck.INVALID ->
                    NaraCollectionCoverageStatus.INVALID
                proof == NaraCollectionCoverageCheck.COMPLETE && normalization == NaraCollectionCoverageCheck.COMPLETE ->
                    NaraCollectionCoverageStatus.VERIFIED
                else -> NaraCollectionCoverageStatus.PENDING
            }
        val reason =
            if (unexpected) {
                NaraCollectionCoverageReason.UNEXPECTED_GROUP
            } else {
                groups
                    .firstOrNull {
                        it.queryProof == NaraCollectionCoverageCheck.INVALID ||
                            it.normalization == NaraCollectionCoverageCheck.INVALID
                    }?.reason
                    ?: groups.firstOrNull { it.reason != null }?.reason
            }
        return NaraCollectionCoverageAssessment(status, proof, normalization, groups, reason)
    }

    /** 빈 집합을 정상 처리로 간주하지 않고 미도착과 처리 실패를 구별한다. */
    private fun verifyGroup(
        plan: NaraCollectionCoveragePlan,
        group: NaraCollectionCoverageGroup,
        pages: List<NaraCollectionCoveragePageEvidence>,
    ): NaraCollectionCoverageGroupAssessment {
        val normalization = normalization(pages)
        val total = pages.firstNotNullOfOrNull { it.metadata?.totalCount }
        val expected = total?.takeIf { it >= 0 }?.let { maxOf(1L, it / plan.pageSize + if (it % plan.pageSize > 0) 1 else 0) }
        val reason =
            when {
                pages.isEmpty() -> NaraCollectionCoverageReason.MISSING_GROUP
                pages.any { it.payloadId == null || it.metadata == null } -> NaraCollectionCoverageReason.MISSING_METADATA
                pages.any { it.metadata?.invalidReason != null } -> pages.firstNotNullOf { it.metadata?.invalidReason }
                pages.any {
                    it.metadata?.group != it.group ||
                        it.metadata.requestPage != it.pageNo ||
                        it.metadata.rowIdentities.size != it.itemCount
                } -> NaraCollectionCoverageReason.JOB_MISMATCH
                pages.any {
                    it.metadata?.windowStart != plan.windowStart ||
                        it.metadata.windowEndExclusive != plan.windowEndExclusive ||
                        it.metadata.requestPageSize != plan.pageSize
                } -> NaraCollectionCoverageReason.REQUEST_MISMATCH
                pages.any { !matchesResponse(it, plan.pageSize) } -> NaraCollectionCoverageReason.RESPONSE_MISMATCH
                total == null || pages.any { it.metadata?.totalCount != total } -> NaraCollectionCoverageReason.TOTAL_COUNT_CHANGED
                expected == null || expected > MAX_PAGES -> NaraCollectionCoverageReason.PAGE_LIMIT_EXCEEDED
                pages.map { it.pageNo }.distinct().size != pages.size -> NaraCollectionCoverageReason.RESPONSE_MISMATCH
                pages.any { it.pageNo !in 1..expected.toInt() } -> NaraCollectionCoverageReason.RESPONSE_MISMATCH
                pages.any { page ->
                    page.itemCount.toLong() !=
                        if (page.pageNo.toLong() <
                            expected
                        ) {
                            plan.pageSize.toLong()
                        } else {
                            total - (expected - 1) * plan.pageSize
                        }
                } -> NaraCollectionCoverageReason.ROW_COUNT_MISMATCH
                pages
                    .flatMap {
                        it.metadata!!.rowIdentities
                    }.let { it.distinct().size != it.size } -> NaraCollectionCoverageReason.DUPLICATE_IDENTITY
                pages.size.toLong() != expected -> NaraCollectionCoverageReason.MISSING_PAGE
                else -> null
            }
        val proof =
            when (reason) {
                null -> NaraCollectionCoverageCheck.COMPLETE
                NaraCollectionCoverageReason.MISSING_GROUP, NaraCollectionCoverageReason.MISSING_PAGE -> NaraCollectionCoverageCheck.PENDING
                else -> NaraCollectionCoverageCheck.INVALID
            }
        val finalReason =
            if (normalization == NaraCollectionCoverageCheck.INVALID &&
                proof != NaraCollectionCoverageCheck.INVALID
            ) {
                NaraCollectionCoverageReason.NORMALIZATION_FAILED
            } else {
                reason
                    ?: when (normalization) {
                        NaraCollectionCoverageCheck.INVALID -> NaraCollectionCoverageReason.NORMALIZATION_FAILED
                        NaraCollectionCoverageCheck.PENDING -> NaraCollectionCoverageReason.PROCESSING
                        else -> null
                    }
            }
        return NaraCollectionCoverageGroupAssessment(
            group,
            proof,
            normalization,
            finalReason,
            expected
                ?.takeIf {
                    it <= MAX_PAGES
                }?.toInt(),
            pages.size,
            total,
        )
    }

    /** 실패·부분 처리·건수 불일치는 영구 실패, 처리 중인 Job은 대기로 판단한다. */
    private fun normalization(pages: List<NaraCollectionCoveragePageEvidence>): NaraCollectionCoverageCheck =
        when {
            pages.any {
                it.jobStatus in setOf(NaraSourcePayloadJobStatus.FAILED, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED) ||
                    it.failedItemCount > 0 ||
                    it.excludedItemCount > 0 ||
                    (it.jobStatus == NaraSourcePayloadJobStatus.PROCESSED && it.succeededItemCount != it.itemCount)
            } -> NaraCollectionCoverageCheck.INVALID
            pages.isEmpty() || pages.any { it.jobStatus != NaraSourcePayloadJobStatus.PROCESSED } -> NaraCollectionCoverageCheck.PENDING
            else -> NaraCollectionCoverageCheck.COMPLETE
        }

    /** 원천 03은 첫 페이지의 명시적 0건만 허용하며, 생략된 응답 page/size를 수신한 값으로 만들지 않는다. */
    private fun matchesResponse(
        page: NaraCollectionCoveragePageEvidence,
        pageSize: Int,
    ): Boolean {
        val metadata = page.metadata ?: return false
        return when (metadata.responseKind) {
            NaraCollectionCoverageResponseKind.PAGE -> metadata.responsePage == page.pageNo && metadata.responsePageSize == pageSize
            NaraCollectionCoverageResponseKind.EXPLICIT_NO_DATA ->
                page.pageNo == 1 &&
                    metadata.totalCount == 0L &&
                    metadata.rowIdentities.isEmpty() &&
                    (metadata.responsePage == null || metadata.responsePage == 1) &&
                    (metadata.responsePageSize == null || metadata.responsePageSize == pageSize)
        }
    }

    /** 하나라도 잘못된 근거가 있으면 실패하며 모든 근거가 완료되어야 전체 완료다. */
    private fun combine(states: List<NaraCollectionCoverageCheck>): NaraCollectionCoverageCheck =
        when {
            NaraCollectionCoverageCheck.INVALID in states -> NaraCollectionCoverageCheck.INVALID
            states.isNotEmpty() && states.all { it == NaraCollectionCoverageCheck.COMPLETE } -> NaraCollectionCoverageCheck.COMPLETE
            else -> NaraCollectionCoverageCheck.PENDING
        }

    private companion object {
        const val MAX_PAGES = 10_000L
    }
}
