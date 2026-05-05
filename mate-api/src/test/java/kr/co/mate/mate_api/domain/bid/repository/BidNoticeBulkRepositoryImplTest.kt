package kr.co.mate.mate_api.domain.bid.repository

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.domain.bid.entity.BidNotice
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@Import(BidNoticeBulkRepositoryImpl::class, TestcontainersConfiguration::class)
class BidNoticeBulkRepositoryImplTest {
    @Autowired
    private lateinit var bidNoticeBulkRepository: BidNoticeBulkRepositoryImpl

    @Autowired
    private lateinit var namedParameterJdbcTemplate: NamedParameterJdbcTemplate

    @Test
    @DisplayName("벌크 인서트가 정상적으로 동작하여 여러 건의 데이터가 저장된다")
    fun bulkInsert_SavesMultipleNotices() {
        // given
        val notice1 =
            BidNotice(
                bidNtceNo = "2024001",
                bidNtceOrd = "00",
                noticeName = "테스트 공고 1",
            )
        val notice2 =
            BidNotice(
                bidNtceNo = "2024002",
                bidNtceOrd = "00",
                noticeName = "테스트 공고 2",
            )

        val notices = listOf(notice1, notice2)

        // when
        bidNoticeBulkRepository.bulkInsert(notices)

        // then
        val count =
            namedParameterJdbcTemplate.jdbcTemplate
                .queryForObject("SELECT COUNT(*) FROM bid_notices", Int::class.java)

        assertThat(count).isEqualTo(2)
    }

    @Test
    @DisplayName("빈 리스트가 전달되면 예외 없이 조기 종료된다")
    fun bulkInsert_EmptyList_DoesNothing() {
        // when
        bidNoticeBulkRepository.bulkInsert(emptyList())

        // then
        val count =
            namedParameterJdbcTemplate.jdbcTemplate
                .queryForObject("SELECT COUNT(*) FROM bid_notices", Int::class.java)

        assertThat(count).isEqualTo(0)
    }
}
