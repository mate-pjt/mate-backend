package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.publicationevidence.BASE_AMOUNT_PUBLICATION_EVIDENCE
import kr.co.mate.mate_api.adapter.out.persistence.bid.publicationevidence.ENRICHMENT_PUBLICATION_EVIDENCE
import kr.co.mate.mate_api.adapter.out.persistence.bid.publicationevidence.PURCHASE_ITEM_PUBLICATION_EVIDENCE
import kr.co.mate.mate_api.adapter.out.persistence.bid.publicationevidence.PublicationEvidenceSql
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceReadPort
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationFact
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 수집 실행, 공고별 수집 대상, 원문 처리 기록이 실제로 연결됐는지 확인해 공개 판단에 쓸 수 있는 기록만 읽는다. */
@Repository
class BidNoticeUserPublicationEvidencePersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeUserPublicationEvidenceReadPort {
    /**
     * 요청한 수집 종류에 맞는 원본 기록들을 연결해 공고별로 가장 먼저 끝난 실제 수집 기록을 반환한다.
     *
     * 데이터베이스에서 수집 실행, 작업, 공고, 원문이 실제로 이어지는지 확인하고 검증이 끝난 결과만 다음 단계에 전달한다.
     *
     * @param collectionRunId 확인할 원본 기록이 속한 활성 수집 실행 ID
     * @param operation 실제 시도 완료 기록을 조회할 수집 종류
     * @return 공고와 필수 항목별 가장 이른 검증 사실, 지원하지 않거나 근거가 없으면 빈 목록
     */
    override fun findFacts(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): List<BidNoticeUserPublicationFact> {
        val sql = EVIDENCE_SQL_BY_OPERATION[operation] ?: return emptyList()

        return dsl
            .resultQuery(sql, collectionRunId, operation.name)
            .fetch(::toFact)
    }

    /** 데이터베이스의 문자열 상태와 필수 ID를 공개 여부 판단에 사용하는 값으로 변환한다. */
    private fun toFact(record: Record): BidNoticeUserPublicationFact =
        BidNoticeUserPublicationFact(
            bidNoticeId = required(record.get("bid_notice_id", Long::class.java), "공개 근거의 공고 ID가 없습니다."),
            requirementType = enumValue(record, "requirement_type", "공개 요구사항"),
            outcome = enumValue(record, "outcome", "공개 시도 결과"),
            evidenceKind = enumValue(record, "evidence_kind", "공개 원본 근거"),
            evidenceCollectionRunId =
                required(record.get("collection_run_id", Long::class.java), "공개 근거의 수집 실행 ID가 없습니다."),
            sourceAttemptedAt =
                required(record.get("attempted_at", OffsetDateTime::class.java), "공개 근거의 terminal 시각이 없습니다."),
        )

    /** 데이터베이스 필수값이 빠졌다면 수집 기록을 신뢰할 수 없으므로 공개 여부를 반영하기 전에 중단한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** 저장된 상태 문자열을 지원하지 않으면 임의로 뜻을 추측하지 않고 중단한다. */
    private inline fun <reified T : Enum<T>> enumValue(
        record: Record,
        fieldName: String,
        label: String,
    ): T {
        val value = required(record.get(fieldName, String::class.java), "$label 값이 없습니다.")
        return enumValues<T>().firstOrNull { it.name == value }
            ?: persistenceError("$label 값이 올바르지 않습니다. value=$value")
    }

    /** 조회 결과에 필수값이 없거나 허용하지 않는 상태가 있으면 내부 저장 오류로 보고한다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        val EVIDENCE_SQL_BY_OPERATION =
            mapOf(
                NaraCollectionRunOperation.LICENSE_LIMIT to ENRICHMENT_PUBLICATION_EVIDENCE,
                NaraCollectionRunOperation.PARTICIPATION_REGION to ENRICHMENT_PUBLICATION_EVIDENCE,
                NaraCollectionRunOperation.BASE_AMOUNT to BASE_AMOUNT_PUBLICATION_EVIDENCE,
                NaraCollectionRunOperation.PURCHASE_ITEM to PURCHASE_ITEM_PUBLICATION_EVIDENCE,
            ).mapValues { (_, evidence) -> evidenceSql(evidence) }

        /**
         * 끝난 수집 작업을 먼저 고르고, 수집 종류별 조각이 찾은 시도 중 공고·항목마다 가장 이른 한 건만 남긴다.
         * 마지막 순위는 시도 시각 뒤에 근거 종류·원본 종류·원본 ID를 사용해 같은 시각에도 한 행을 안정적으로 선택한다.
         */
        private fun evidenceSql(evidence: PublicationEvidenceSql): String =
            """
            WITH requested AS (
                SELECT ?::bigint AS collection_run_id, ?::varchar AS operation
            ),
            terminal_operation AS (
                SELECT operation.collection_run_id, operation.operation, operation.status, operation.completed_at, operation.id
                FROM requested
                JOIN nara_collection_runs collection_run
                  ON collection_run.id = requested.collection_run_id
                 AND collection_run.deleted_at IS NULL
                JOIN nara_collection_run_operations operation
                  ON operation.collection_run_id = collection_run.id
                 AND operation.operation = requested.operation
                 AND operation.status IN ('COMPLETED', 'PARTIALLY_FAILED', 'FAILED')
                 AND operation.completed_at IS NOT NULL
                 AND operation.deleted_at IS NULL
            ),
            ${evidence.supportingCtes?.plus(",").orEmpty()}
            candidates(
                bid_notice_id, requirement_type, attempted_at, outcome, evidence_kind, collection_run_id, source_order, evidence_order
            ) AS (
                ${evidence.candidates}
            ),
            ranked AS (
                SELECT
                    candidate.*,
                    ROW_NUMBER() OVER (
                        PARTITION BY candidate.bid_notice_id, candidate.requirement_type
                        ORDER BY
                            candidate.attempted_at,
                            candidate.evidence_kind,
                            candidate.source_order,
                            candidate.evidence_order
                    ) AS evidence_rank
                FROM candidates candidate
            )
            SELECT bid_notice_id, requirement_type, attempted_at, outcome, evidence_kind, collection_run_id
            FROM ranked
            WHERE evidence_rank = 1
            ORDER BY bid_notice_id, requirement_type
            """
    }
}
