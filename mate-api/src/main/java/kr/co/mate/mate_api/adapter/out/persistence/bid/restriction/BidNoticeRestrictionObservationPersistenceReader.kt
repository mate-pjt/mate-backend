package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionDiagnosticKey
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionObservationKey
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionObservationKind
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionQueryGroup
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionQueryScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** 제한 수집의 필요한 요청 필드와 저장된 관측 기준만 읽는다. 응답 본문이나 성공 판단은 다루지 않는다. */
@Repository
class BidNoticeRestrictionObservationPersistenceReader(
    private val dsl: DSLContext,
) {
    /**
     * @param type 업종 또는 지역 원문 테이블을 선택하는 제한 종류
     * @param collectionRunId 이미 잠긴 완료 실행
     * @return 해당 실행 원문의 요청 정보. 원문이 없는 실행은 빈 map이다.
     * @throws IllegalArgumentException 지원하지 않는 종류 또는 손상된 요청 metadata인 경우
     */
    fun readSources(
        type: BidNoticeEnrichmentType,
        collectionRunId: Long,
    ): Map<Long, RestrictionStoredObservation> {
        val table = sourceTable(type)
        return dsl
            .fetch(
                """
                select p.id, p.fetched_at, p.request_scope, p.raw_bid_ntce_no, p.raw_bid_ntce_ord,
                       p.item_count, j.page_no, j.business_type, j.status, j.failed_item_count, j.succeeded_item_count,
                       p.request_params ->> 'inqryDiv' as query_type,
                       p.request_params ->> 'inqryBgnDt' as query_start,
                       p.request_params ->> 'inqryEndDt' as query_end,
                       p.request_params ->> 'numOfRows' as page_size
                from $table p join nara_source_payload_processing_jobs j on j.id = p.processing_job_id
                where p.collection_run_id = ? and p.deleted_at is null and j.deleted_at is null
                """.trimIndent(),
                collectionRunId,
            ).associate { row ->
                val id = row.get("id", Long::class.javaObjectType)!!
                id to
                    RestrictionStoredObservation(
                        key = BidNoticeRestrictionObservationKey(row.get("fetched_at", OffsetDateTime::class.java)!!.toInstant(), id),
                        scope = BidNoticeRestrictionQueryScope.valueOf(row.get("request_scope", String::class.java)!!),
                        rawKey = row.get("raw_bid_ntce_no", String::class.java) to row.get("raw_bid_ntce_ord", String::class.java),
                        itemCount = row.get("item_count", Int::class.javaObjectType),
                        pageNo = row.get("page_no", Int::class.javaObjectType),
                        businessType = row.get("business_type", String::class.java),
                        queryType = row.get("query_type", String::class.java),
                        windowStart = parseWindow(row.get("query_start", String::class.java)),
                        windowEnd = parseWindow(row.get("query_end", String::class.java)),
                        pageSize = row.get("page_size", String::class.java)?.toInt(),
                        status = row.get("status", String::class.java)!!,
                        failedItemCount = row.get("failed_item_count", Int::class.javaObjectType) ?: 0,
                        succeededItemCount = row.get("succeeded_item_count", Int::class.javaObjectType) ?: 0,
                    )
            }
    }

    /**
     * @param type 원문 ID의 실제 테이블을 결정하는 제한 종류
     * @param noticeIds 완료 transaction이 잠근 공고 집합
     * @return 기존 성공 게시와 최근 진단 기준. 기준이 없는 과거 행은 map에 넣지 않는다.
     * @throws IllegalArgumentException nullable 쌍 또는 진단 원문 유형·실행 연결이 손상된 경우
     */
    fun readKeys(
        type: BidNoticeEnrichmentType,
        noticeIds: Set<Long>,
    ): RestrictionStoredKeys {
        if (noticeIds.isEmpty()) return RestrictionStoredKeys(emptyMap(), emptyMap())
        val source = sourceTable(type)
        val publication =
            if (type ==
                BidNoticeEnrichmentType.LICENSE_LIMIT
            ) {
                "bid_notice_license_limit_publications"
            } else {
                "bid_notice_participation_region_publications"
            }
        val placeholders = noticeIds.joinToString(",") { "?" }
        val published =
            dsl
                .fetch(
                    """
                    select bid_notice_id, observed_at, observation_source_payload_id
                    from $publication where bid_notice_id in ($placeholders)
                    """.trimIndent(),
                    *noticeIds.toTypedArray(),
                ).mapNotNull { row ->
                    val at = row.get("observed_at", OffsetDateTime::class.java)
                    val sourceId = row.get("observation_source_payload_id", Long::class.javaObjectType)
                    require((at == null) == (sourceId == null)) { "정상 게시 관측 기준이 불완전합니다." }
                    at?.let {
                        row.get(
                            "bid_notice_id",
                            Long::class.javaObjectType,
                        )!! to BidNoticeRestrictionObservationKey(it.toInstant(), sourceId!!)
                    }
                }.toMap()
        val diagnostics =
            dsl
                .fetch(
                    """
                    select e.bid_notice_id, e.collection_run_id, e.diagnostic_observed_at, e.diagnostic_kind,
                           e.diagnostic_source_payload_id, p.id as verified_source_id
                    from bid_notice_enrichment_statuses e
                    left join $source p on p.id = e.diagnostic_source_payload_id
                        and p.collection_run_id = e.collection_run_id and p.collection_operation = ?
                    where e.enrichment_type = ? and e.deleted_at is null and e.bid_notice_id in ($placeholders)
                    """.trimIndent(),
                    type.name,
                    type.name,
                    *noticeIds.toTypedArray(),
                ).mapNotNull { row ->
                    val at = row.get("diagnostic_observed_at", OffsetDateTime::class.java)
                    val kind = row.get("diagnostic_kind", String::class.java)
                    val sourceId = row.get("diagnostic_source_payload_id", Long::class.javaObjectType)
                    if (at == null) {
                        require(kind == null && sourceId == null) { "최근 진단 관측 기준이 불완전합니다." }
                        null
                    } else {
                        require(kind != null) { "최근 진단 관측 종류가 없습니다." }
                        if (kind == "FETCHED") {
                            require(row.get("verified_source_id", Long::class.javaObjectType) == sourceId && sourceId != null) {
                                "최근 진단 원문 종류 또는 실행이 일치하지 않습니다."
                            }
                        }
                        row.get("bid_notice_id", Long::class.javaObjectType)!! to
                            BidNoticeRestrictionDiagnosticKey(
                                at.toInstant(),
                                BidNoticeRestrictionObservationKind.valueOf(kind),
                                sourceId,
                                row.get("collection_run_id", Long::class.javaObjectType)!!,
                            )
                    }
                }.toMap()
        return RestrictionStoredKeys(published, diagnostics)
    }

    /**
     * @param collectionRunId 미응답 진단의 근거가 되는 실행
     * @return 해당 실행의 실제 시작 시각. 정상 게시 관측 시각으로 사용하지 않는다.
     * @throws IllegalArgumentException 실행의 시작 시각이 없는 경우
     */
    fun readStartedAt(collectionRunId: Long): Instant =
        requireNotNull(
            dsl
                .fetchOne("select started_at from nara_collection_runs where id = ? and deleted_at is null", collectionRunId)
                ?.get("started_at", OffsetDateTime::class.java),
        ) { "수집 실행 시작 시각이 없습니다." }.toInstant()

    /** 테이블명은 외부 값이 아닌 두 제한 종류의 고정 목록에서만 선택한다. */
    private fun sourceTable(type: BidNoticeEnrichmentType): String =
        when (type) {
            BidNoticeEnrichmentType.LICENSE_LIMIT -> "bid_notice_license_limit_source_payloads"
            BidNoticeEnrichmentType.PARTICIPATION_REGION -> "bid_notice_participation_region_source_payloads"
            else -> throw IllegalArgumentException("관측 기준을 지원하지 않는 제한 종류입니다.")
        }

    /** 나라장터 요청의 분 단위 한국 시각을 변환한다. 누락된 과거 필드는 추정하지 않는다. */
    private fun parseWindow(value: String?): Instant? =
        value?.let {
            LocalDateTime
                .parse(
                    it,
                    DateTimeFormatter.ofPattern("uuuuMMddHHmm").withResolverStyle(ResolverStyle.STRICT),
                ).toInstant(ZoneOffset.ofHours(9))
        }
}

/** 원문별 요청 범위와 수집 시각. itemCount null은 정상 빈응답의 증거가 아니다. */
data class RestrictionStoredObservation(
    val key: BidNoticeRestrictionObservationKey,
    val scope: BidNoticeRestrictionQueryScope,
    val rawKey: Pair<String?, String?>,
    val itemCount: Int?,
    val pageNo: Int?,
    val businessType: String?,
    val queryType: String?,
    val windowStart: Instant?,
    val windowEnd: Instant?,
    val pageSize: Int?,
    val status: String,
    val failedItemCount: Int,
    val succeededItemCount: Int,
) {
    /**
     * @param noticeId 단건 원문의 검증된 대상 공고. WINDOW에는 null을 전달한다.
     * @return 조회 의미가 같은 페이지만 묶는 metadata. 없는 값은 그대로 null이다.
     */
    fun group(noticeId: Long?): BidNoticeRestrictionQueryGroup =
        BidNoticeRestrictionQueryGroup(
            scope,
            businessType,
            queryType,
            noticeId,
            windowStart,
            windowEnd,
            pageSize,
        )
}

/** 서로 독립적으로 비교할 기존 정상 게시 기준과 최근 진단 기준이다. */
data class RestrictionStoredKeys(
    val published: Map<Long, BidNoticeRestrictionObservationKey>,
    val diagnostics: Map<Long, BidNoticeRestrictionDiagnosticKey>,
)
