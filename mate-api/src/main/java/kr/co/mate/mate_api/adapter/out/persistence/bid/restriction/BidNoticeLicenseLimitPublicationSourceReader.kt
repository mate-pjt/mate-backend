package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATION_SOURCES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 같은 DB snapshot의 게시 메타데이터와 선택 원문을 검산한다. 저장 원문의 soft delete는 게시 근거를 지우지 않는다. */
@Repository
class BidNoticeLicenseLimitPublicationSourceReader(
    private val dsl: DSLContext,
) {
    /**
     * 잠금으로 게시 교체를 막은 공고들의 선택 집합을 한 번에 읽는다.
     * @param noticeIds 현재 트랜잭션에서 게시 행을 잠근 공고 집합
     * @return 공고별 선택 집합과 기록 여부. 없는 게시 행은 결과에 포함하지 않는다.
     * @throws MateException 기록된 원문 수·소유 실행·대표 원문이 불일치하는 경우
     */
    fun read(noticeIds: Collection<Long>): Map<Long, LicensePublicationSources> {
        if (noticeIds.isEmpty()) return emptyMap()
        val p = BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
        val m = BID_NOTICE_LICENSE_LIMIT_PUBLICATION_SOURCES
        val s = BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
        val rows =
            dsl
                .select(
                    p.BID_NOTICE_ID,
                    p.COLLECTION_RUN_ID,
                    p.SOURCE_PAYLOAD_ID,
                    p.SELECTED_SOURCE_COUNT,
                    m.SOURCE_PAYLOAD_ID,
                    s.COLLECTION_RUN_ID,
                ).from(p)
                .leftJoin(m)
                .on(m.BID_NOTICE_ID.eq(p.BID_NOTICE_ID))
                .leftJoin(s)
                .on(s.ID.eq(m.SOURCE_PAYLOAD_ID))
                .where(p.BID_NOTICE_ID.`in`(noticeIds))
                .and(p.OUTCOME.eq("HAS_ROWS"))
                .fetch()
        return rows.groupBy { requireNotNull(it[p.BID_NOTICE_ID]) }.mapValues { (id, values) ->
            val first = values.first()
            validate(
                id,
                requireNotNull(first[p.SOURCE_PAYLOAD_ID]),
                requireNotNull(first[p.COLLECTION_RUN_ID]),
                first[p.SELECTED_SOURCE_COUNT],
                values.mapNotNull { row -> row[m.SOURCE_PAYLOAD_ID]?.let { it to row[s.COLLECTION_RUN_ID] } }.toMap(),
            )
        }
    }

    /**
     * 한 SQL에서 읽은 게시와 membership의 일치 여부를 확인한다.
     * @param noticeId 검산할 공고
     * @param representativeId 게시가 보관한 대표 원문
     * @param runId 게시 원문을 수집한 실행
     * @param recordedCount NULL은 선택 집합을 기록하기 전 게시, 양수는 기록한 정확한 원문 수
     * @param memberRuns 선택 원문별 실제 소유 실행. NULL 값은 연결 원문을 찾지 못했음을 뜻한다.
     * @return 검산한 전체 선택 원문. 과거 게시만 대표 원문 하나로 복원한다.
     * @throws MateException 기록된 집합이 없거나 수·소유 실행·대표 원문이 불일치하는 경우
     */
    fun validate(
        noticeId: Long,
        representativeId: Long,
        runId: Long,
        recordedCount: Int?,
        memberRuns: Map<Long, Long?>,
    ): LicensePublicationSources {
        if (recordedCount == null) {
            if (memberRuns.isNotEmpty()) invalid(noticeId)
            return LicensePublicationSources(null, setOf(representativeId))
        }
        if (recordedCount <= 0 ||
            memberRuns.size != recordedCount ||
            representativeId !in memberRuns ||
            memberRuns.values.any { it != runId }
        ) {
            invalid(noticeId)
        }
        return LicensePublicationSources(recordedCount, memberRuns.keys.toSet())
    }

    private fun invalid(noticeId: Long): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "게시 선택 원문 집합이 저장 근거와 일치하지 않습니다. bidNoticeId=$noticeId")
}

/** 저장된 선택 집합. count NULL은 과거 단일 대표 원문 게시를 뜻한다. */
data class LicensePublicationSources(
    val recordedCount: Int?,
    val sourcePayloadIds: Set<Long>,
)
