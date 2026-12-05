package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyProfilePhotoUpdatePersistenceAdapterTest {
    @Autowired
    private lateinit var adapter: CompanyProfilePhotoUpdatePersistenceAdapter

    @Autowired
    private lateinit var readAdapter: CompanyBasicProfileQueryPersistenceAdapter

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `사진 key와 수정 시각을 바꾸고 기본 정보 조회가 새 key를 읽는다`() {
        val companyId = insertCompany("9281281281")

        val replaced = adapter.replace(companyId, PHOTO_KEY, CHANGED_AT)

        assertThat(replaced).isTrue()
        val stored = requireNotNull(readAdapter.findActive(companyId))
        assertThat(stored.profilePhotoKey).isEqualTo(PHOTO_KEY)
        assertThat(stored.updatedAt).isAtSameInstantAs(CHANGED_AT)
    }

    @Test
    fun `삭제된 회사는 바꾸지 않고 false다`() {
        val companyId = insertCompany("9281281282", deleted = true)

        assertThat(adapter.replace(companyId, PHOTO_KEY, CHANGED_AT)).isFalse()
        assertThat(jdbc.queryForObject("SELECT logo_url FROM companies WHERE id = ?", String::class.java, companyId)).isNull()
    }

    private fun insertCompany(
        businessNumber: String,
        deleted: Boolean = false,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type,company_name,business_number,representative_name,zip_code,base_address,detail_address,
                     established_year,phone,verification_status,created_at,updated_at,deleted_at)
                VALUES ('CONSTRUCTION','메이트건설',?,'김대표','04524','서울시 중구','101호',
                        2020,'02-1234-5678','LEGACY',?,?,?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
                CREATED_AT,
                CREATED_AT,
                if (deleted) CREATED_AT.plusDays(1) else null,
            ),
        )

    private companion object {
        const val PHOTO_KEY = "managed/company-documents/1/profile-photo/40000000-0000-0000-0000-000000000281/promotion"
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-12-01T10:00:00+09:00")
        val CHANGED_AT: OffsetDateTime = OffsetDateTime.parse("2026-12-05T10:00:00+09:00")
    }
}
