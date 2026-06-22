package kr.co.mate.mate_api.domain.bid.entity

import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceException
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.domain.company.entity.Industry
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.hibernate.exception.ConstraintViolationException
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@SpringBootTest
@ActiveProfiles("local")
@Transactional
@Import(TestcontainersConfiguration::class)
@TestPropertySource(properties = ["spring.jpa.hibernate.ddl-auto=none"])
class BidNoticeRelationJpaMappingTest {
    @Autowired
    private lateinit var entityManager: EntityManager

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Nested
    @DisplayName("Region JPA 매핑")
    inner class RegionMapping {
        @DisplayName("parent-child Region 저장 후 재조회하면 parent FK가 유지된다")
        @Test
        fun findById_childRegion_hydratesParentRegion() {
            val parent = Region(code = "11", name = "서울특별시", depth = 1)
            entityManager.persist(parent)
            val child =
                Region(
                    code = "11680",
                    name = "강남구",
                    depth = 2,
                    parent = parent,
                )
            entityManager.persist(child)
            entityManager.flush()
            val childId = child.id!!
            entityManager.clear()

            val found = entityManager.find(Region::class.java, childId)

            assertThat(found.code).isEqualTo("11680")
            assertThat(found.name).isEqualTo("강남구")
            assertThat(found.depth).isEqualTo(2)
            assertThat(found.parent?.code).isEqualTo("11")
        }

        @DisplayName("같은 code의 Region을 두 번 저장하면 unique constraint 위반이 발생한다")
        @Test
        fun persist_duplicateRegionCode_throwsConstraintViolation() {
            entityManager.persist(Region(code = "11", name = "서울특별시", depth = 1))
            entityManager.flush()

            assertThatThrownBy {
                entityManager.persist(Region(code = "11", name = "서울", depth = 1))
                entityManager.flush()
            }.isInstanceOfAny(
                ConstraintViolationException::class.java,
                PersistenceException::class.java,
            )
        }

        @DisplayName("softDelete된 Region은 일반 JPQL 조회에서 제외된다")
        @Test
        fun findAll_softDeletedRegion_excludesDeletedRow() {
            val region = Region(code = "11", name = "서울특별시", depth = 1)
            entityManager.persist(region)
            entityManager.flush()
            region.softDelete(FIXED_CLOCK)
            entityManager.flush()
            entityManager.clear()

            val regions =
                entityManager
                    .createQuery("SELECT r FROM Region r", Region::class.java)
                    .resultList
            val rawDeletedAt =
                jdbcTemplate.queryForObject(
                    "SELECT deleted_at IS NOT NULL FROM regions WHERE id = ?",
                    Boolean::class.java,
                    region.id,
                )

            assertThat(regions).isEmpty()
            assertThat(rawDeletedAt).isTrue()
        }
    }

    @Nested
    @DisplayName("BidNotice relation JPA 매핑")
    inner class BidNoticeRelationMapping {
        @DisplayName("첨부파일 저장 후 raw SQL로 FK와 파일 컬럼을 확인한다")
        @Test
        fun persist_attachment_storesBidNoticeForeignKeyAndFileColumns() {
            val bidNotice = persistBidNotice()
            val attachment =
                BidNoticeAttachment(
                    bidNotice = bidNotice,
                    fileName = "공고문.pdf",
                    fileUrl = "https://example.com/files/notice.pdf",
                )
            entityManager.persist(attachment)
            entityManager.flush()

            val row =
                jdbcTemplate.queryForMap(
                    """
                    SELECT bid_notice_id, file_name, file_url
                    FROM bid_notice_attachments
                    WHERE id = ?
                    """.trimIndent(),
                    attachment.id,
                )

            assertThat(row["bid_notice_id"]).isEqualTo(bidNotice.id)
            assertThat(row["file_name"]).isEqualTo("공고문.pdf")
            assertThat(row["file_url"]).isEqualTo("https://example.com/files/notice.pdf")
        }

        @DisplayName("입찰공고 업종 저장 후 raw SQL로 FK와 is_main 컬럼을 확인한다")
        @Test
        fun persist_bidNoticeIndustry_storesForeignKeysAndIsMain() {
            val bidNotice = persistBidNotice("202605190002")
            val industry = persistIndustry()
            val bidNoticeIndustry =
                BidNoticeIndustry(
                    bidNotice = bidNotice,
                    industry = industry,
                    isMain = true,
                )
            entityManager.persist(bidNoticeIndustry)
            entityManager.flush()

            val row =
                jdbcTemplate.queryForMap(
                    """
                    SELECT bid_notice_id, industry_id, is_main
                    FROM bid_notice_industries
                    WHERE id = ?
                    """.trimIndent(),
                    bidNoticeIndustry.id,
                )

            assertThat(row["bid_notice_id"]).isEqualTo(bidNotice.id)
            assertThat(row["industry_id"]).isEqualTo(industry.id)
            assertThat(row["is_main"]).isEqualTo(true)
        }

        @DisplayName("입찰공고 참여지역 저장 후 raw SQL로 FK 컬럼을 확인한다")
        @Test
        fun persist_participationRegion_storesForeignKeys() {
            val bidNotice = persistBidNotice("202605190003")
            val region = persistRegion()
            val participationRegion =
                BidNoticeParticipationRegion(
                    bidNotice = bidNotice,
                    region = region,
                )
            entityManager.persist(participationRegion)
            entityManager.flush()

            val row =
                jdbcTemplate.queryForMap(
                    """
                    SELECT bid_notice_id, region_id
                    FROM bid_notice_participation_regions
                    WHERE id = ?
                    """.trimIndent(),
                    participationRegion.id,
                )

            assertThat(row["bid_notice_id"]).isEqualTo(bidNotice.id)
            assertThat(row["region_id"]).isEqualTo(region.id)
        }
    }

    @Nested
    @DisplayName("DDL 정합성")
    inner class DdlConsistency {
        @DisplayName("relation 테이블 주요 컬럼의 NOT NULL과 길이 제약이 존재한다")
        @Test
        fun migration_relationColumns_haveNullabilityAndLengthConstraints() {
            val columns =
                jdbcTemplate
                    .queryForList(
                        """
                        SELECT table_name, column_name, is_nullable, character_maximum_length
                        FROM information_schema.columns
                        WHERE table_name IN (
                            'regions',
                            'bid_notice_attachments',
                            'bid_notice_industries',
                            'bid_notice_participation_regions'
                        )
                        """.trimIndent(),
                    ).associateBy { "${it["table_name"]}.${it["column_name"]}" }

            assertThat(columns["regions.code"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["regions.code"]?.get("character_maximum_length")).isEqualTo(20)
            assertThat(columns["regions.name"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["regions.name"]?.get("character_maximum_length")).isEqualTo(100)
            assertThat(columns["regions.depth"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["bid_notice_attachments.bid_notice_id"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["bid_notice_attachments.file_name"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["bid_notice_attachments.file_name"]?.get("character_maximum_length")).isEqualTo(200)
            assertThat(columns["bid_notice_attachments.file_url"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["bid_notice_attachments.file_url"]?.get("character_maximum_length")).isEqualTo(1000)
            assertThat(columns["bid_notice_industries.bid_notice_id"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["bid_notice_industries.industry_id"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["bid_notice_industries.is_main"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["bid_notice_participation_regions.bid_notice_id"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["bid_notice_participation_regions.region_id"]?.get("is_nullable")).isEqualTo("NO")
        }
    }

    private fun persistBidNotice(bidNtceNo: String = "202605190001"): BidNotice {
        val bidNotice =
            BidNotice(
                bidNtceNo = bidNtceNo,
                bidNtceOrd = "00",
                noticeName = "테스트 공고",
            )
        entityManager.persist(bidNotice)
        return bidNotice
    }

    private fun persistRegion(): Region {
        val region = Region(code = "11", name = "서울특별시", depth = 1)
        entityManager.persist(region)
        return region
    }

    private fun persistIndustry(): Industry {
        val industry = Industry(name = "토목")
        entityManager.persist(industry)
        return industry
    }

    companion object {
        private val ZONE_SEOUL = ZoneId.of("Asia/Seoul")
        private val FIXED_CLOCK =
            Clock.fixed(
                LocalDate.of(2026, 5, 19).atStartOfDay().toInstant(ZoneOffset.ofHours(9)),
                ZONE_SEOUL,
            )
    }
}
