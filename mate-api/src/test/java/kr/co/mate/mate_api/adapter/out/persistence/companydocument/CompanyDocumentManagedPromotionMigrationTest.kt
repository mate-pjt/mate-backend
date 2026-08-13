package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CompanyDocumentManagedPromotionMigrationTest {
    @Test
    fun `V53은 managed 승격 intent copy commit cleanup 상태와 due index를 선언한다`() {
        val sql =
            requireNotNull(javaClass.classLoader.getResource("db/migration/V53__durable_company_document_managed_promotion.sql"))
                .readText()

        assertThat(sql).contains(
            "CREATE TABLE company_document_managed_promotions",
            "FOREIGN KEY (ocr_job_id, version_id)",
            "ON DELETE CASCADE",
            "'PREPARED', 'COPIED', 'RECONCILING', 'COMMITTED', 'CLEANED'",
            "target_version_id VARCHAR(1024)",
            "lease_owner",
            "purge_pass_count INTEGER NOT NULL DEFAULT 0",
            "idx_company_document_managed_promotions_reconcile",
            "uq_company_document_managed_promotions_target",
            "(/[0-9a-f-]{36})?\$",
            "status IN ('VERIFICATION_FAILED', 'VERIFICATION_REJECTED')",
            "quarantine_purge_pending BOOLEAN NOT NULL DEFAULT FALSE",
            "status IN ('UPLOAD_READY', 'OCR_FAILED', 'REUPLOAD_REQUIRED')",
            "idx_company_document_versions_quarantine_purge",
        )
        assertThat(sql).doesNotContain("uq_company_document_managed_promotions_unresolved_version")
    }
}
