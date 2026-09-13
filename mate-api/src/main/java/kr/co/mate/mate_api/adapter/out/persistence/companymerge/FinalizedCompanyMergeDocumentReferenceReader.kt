package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.util.UUID

/** 원본 version의 외부 인증·등록 참조와 세 저장 위치의 교차 소유를 문서별로 조회한다. */
@Component
internal class FinalizedCompanyMergeDocumentReferenceReader(
    private val dsl: DSLContext,
) {
    /**
     * 회사와 원본 문서를 잠근 transaction에서 다른 회사 또는 미귀속 문서가 필요한 원본 문서를 찾는다.
     * @param sourceCompanyId 삭제 대상 원본 회사로 현재 문서 행 잠금을 보유해야 한다
     * @return 보호해야 하는 원본 문서 ID 집합. 외부 참조가 없으면 빈 집합
     */
    fun protectedDocumentIds(sourceCompanyId: Long): Set<UUID> =
        dsl
            .resultQuery(
                """
                WITH locations AS (
                    SELECT d.id document_id, d.company_id, v.storage_bucket bucket, v.storage_key object_key
                    FROM company_document_versions v JOIN company_documents d ON d.id=v.document_id
                    UNION ALL
                    SELECT d.id, d.company_id, v.quarantine_storage_bucket, v.quarantine_storage_key
                    FROM company_document_versions v JOIN company_documents d ON d.id=v.document_id
                    WHERE v.quarantine_storage_bucket IS NOT NULL AND v.quarantine_storage_key IS NOT NULL
                    UNION ALL
                    SELECT d.id, d.company_id, p.target_bucket, p.target_key
                    FROM company_document_managed_promotions p
                    JOIN company_document_versions v ON v.id=p.version_id
                    JOIN company_documents d ON d.id=v.document_id
                )
                SELECT d.id FROM company_documents d WHERE d.company_id=? AND (
                    EXISTS (SELECT 1 FROM company_document_versions v JOIN companies c ON c.verified_by_document_version_id=v.id
                            WHERE v.document_id=d.id AND c.id<>d.company_id)
                    OR EXISTS (SELECT 1 FROM company_document_versions v JOIN business_identities i ON i.verified_document_version_id=v.id
                               WHERE v.document_id=d.id)
                    OR EXISTS (SELECT 1 FROM company_registration_requests r
                               WHERE r.document_id=d.id AND r.company_id<>d.company_id)
                    OR EXISTS (SELECT 1 FROM locations owned JOIN locations other
                               ON owned.bucket=other.bucket AND owned.object_key=other.object_key
                               WHERE owned.document_id=d.id AND other.company_id IS DISTINCT FROM d.company_id)
                )
                """.trimIndent(),
                sourceCompanyId,
            ).fetch()
            .map { it.get(0, UUID::class.java) }
            .toSet()
}
