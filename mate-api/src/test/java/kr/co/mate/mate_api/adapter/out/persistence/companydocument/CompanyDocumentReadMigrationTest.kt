package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CompanyDocumentReadMigrationTest {
    @Test
    fun `V49는 nullable metadata와 validity 제약 및 current version backfill을 선언한다`() {
        val sql =
            requireNotNull(javaClass.getResource("/db/migration/V49__company_document_read_access_metadata.sql"))
                .readText()

        assertThat(sql)
            .contains(
                "uploader_display_name_snapshot VARCHAR(100)",
                "valid_from DATE",
                "valid_until DATE",
                "activated_at TIMESTAMPTZ",
                "valid_from <= valid_until",
                "account.name",
                "document.current_version_id = version.id",
                "version_number >= 2",
            ).doesNotContain("version.version_number = 1", "ALTER TABLE company_documents")
    }
}
