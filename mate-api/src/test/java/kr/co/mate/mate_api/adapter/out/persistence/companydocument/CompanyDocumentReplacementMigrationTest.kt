package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CompanyDocumentReplacementMigrationTest {
    @Test
    fun `V50은 같은 document 단일 candidate와 REPLACED lifecycle을 선언한다`() {
        val sql =
            requireNotNull(javaClass.getResource("/db/migration/V50__company_document_replacement_version.sql"))
                .readText()

        assertThat(sql)
            .contains(
                "replacement_candidate_version_id UUID",
                "replacement_candidate_version_id <> current_version_id",
                "FOREIGN KEY (replacement_candidate_version_id, id)",
                "FOREIGN KEY (replaces_version_id, document_id)",
                "uq_company_documents_active_company_type",
                "'REPLACED'",
                "status <> 'REPLACED' OR activated_at IS NOT NULL",
                "managed_cleanup_pending BOOLEAN NOT NULL DEFAULT FALSE",
                "chk_company_document_versions_managed_cleanup",
                "status = 'VERIFICATION_REJECTED'",
                "OR managed_cleanup_pending = FALSE",
            )
    }
}
