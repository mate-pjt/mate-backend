package kr.co.mate.mate_api.domain.bid.repository;

import kr.co.mate.mate_api.domain.bid.entity.BidNotice;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@Import({BidNoticeBulkRepositoryImpl.class, kr.co.mate.mate_api.TestcontainersConfiguration.class})
class BidNoticeBulkRepositoryImplTest {

    @Autowired
    private BidNoticeBulkRepositoryImpl bidNoticeBulkRepository;

    @Autowired
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Test
    @DisplayName("벌크 인서트가 정상적으로 동작하여 여러 건의 데이터가 저장된다")
    void bulkInsert_SavesMultipleNotices() {
        // given
        BidNotice notice1 = BidNotice.builder()
                .bidNtceNo("2024001")
                .bidNtceOrd("00")
                .noticeName("테스트 공고 1")
                .build();
        BidNotice notice2 = BidNotice.builder()
                .bidNtceNo("2024002")
                .bidNtceOrd("00")
                .noticeName("테스트 공고 2")
                .build();

        List<BidNotice> notices = List.of(notice1, notice2);

        // when
        bidNoticeBulkRepository.bulkInsert(notices);

        // then
        Integer count = namedParameterJdbcTemplate.getJdbcTemplate()
                .queryForObject("SELECT COUNT(*) FROM bid_notices", Integer.class);
        
        assertThat(count).isEqualTo(2);
    }

    @Test
    @DisplayName("빈 리스트가 전달되면 예외 없이 조기 종료된다")
    void bulkInsert_EmptyList_DoesNothing() {
        // when
        bidNoticeBulkRepository.bulkInsert(List.of());

        // then
        Integer count = namedParameterJdbcTemplate.getJdbcTemplate()
                .queryForObject("SELECT COUNT(*) FROM bid_notices", Integer.class);
        assertThat(count).isEqualTo(0); // DB에는 기존 데이터만 있거나 0건이어야 함
    }
}
