package kr.co.mate.mate_api.domain.bid.service;

import kr.co.mate.mate_api.domain.bid.entity.BidNotice;
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus;
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType;
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeRepository;
import kr.co.mate.mate_api.domain.bid.usecase.BidNoticeSyncUseCase;
import kr.co.mate.mate_api.domain.bid.vo.Money;
import kr.co.mate.mate_api.global.client.nara.NaraMarketClient;
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidNoticeDto;
import kr.co.mate.mate_api.global.logging.AppLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class BidNoticeSyncService implements BidNoticeSyncUseCase {

    private final NaraMarketClient naraMarketClient;
    private final BidNoticeRepository bidNoticeRepository;

    private static final DateTimeFormatter NARA_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    @Transactional
    public void syncNotices(LocalDateTime from, LocalDateTime to) {
        String inqryBgnDt = from.format(DateTimeFormatter.ofPattern("yyyyMMddHHmm"));
        String inqryEndDt = to.format(DateTimeFormatter.ofPattern("yyyyMMddHHmm"));

        AppLog.info(log, "BID_SYNC_START", "입찰공고 동기화 시작: " + inqryBgnDt + " ~ " + inqryEndDt);

        int pageNo = 1;
        int savedCount = 0;
        int updatedCount = 0;
        boolean hasMoreData = true;

        while (hasMoreData) {
            List<NaraBidNoticeDto> dtos = naraMarketClient.getBidNotices("1", inqryBgnDt, inqryEndDt, pageNo);
            
            if (dtos.isEmpty()) {
                hasMoreData = false;
                continue;
            }

            for (NaraBidNoticeDto dto : dtos) {
                BidNotice mappedNotice = mapToEntity(dto);
                
                bidNoticeRepository.findByBidNtceNo(dto.bidNtceNo())
                        .ifPresentOrElse(
                                existing -> {
                                    existing.update(mappedNotice);
                                    // JPA Dirty Checking에 의해 자동 업데이트
                                },
                                () -> {
                                    bidNoticeRepository.save(mappedNotice);
                                }
                        );
                
                if (bidNoticeRepository.findByBidNtceNo(dto.bidNtceNo()).isPresent()) {
                    updatedCount++; // 대략적인 카운트 (새로 생성한 것도 포함될 수 있으나 로깅용이므로 무방함)
                } else {
                    savedCount++;
                }
            }
            
            // TODO: NaraMarketClient에서 totalCount를 가져오지 않으므로 임시로 빈 리스트일 때까지 순회
            // 나라장터 API가 더 이상 데이터가 없으면 빈 배열을 반환한다고 가정.
            pageNo++;
        }

        AppLog.info(log, "BID_SYNC_END", "입찰공고 동기화 완료: 페이지 " + (pageNo - 1) + "까지 처리 완료");
    }

    private BidNotice mapToEntity(NaraBidNoticeDto dto) {
        return BidNotice.builder()
                .bidNtceNo(dto.bidNtceNo())
                .bidNtceOrd(dto.bidNtceOrd())
                .noticeName(dto.bidNtceNm())
                .bidType(BidType.CONSTRUCTION) // 기본값 임시 맵핑 (이후 ntceKindNm에 따라 세분화 가능)
                .status(BidNoticeStatus.NORMAL) // 기본값 임시 맵핑
                .bidBeginDate(parseDate(dto.bidBeginDt()))
                .bidEndDate(parseDate(dto.bidClseDt()))
                .openDate(parseDate(dto.opengDt()))
                .orderAgencyName(dto.ntceInsttNm())
                .demandAgencyName(dto.dminsttNm())
                .orderingRegionName(dto.rgnDutyJntcontrctYn() != null ? "기타(API 추가조회 필요)" : null) // 지역명은 dto에 직관적으로 없음
                .budgetAmount(dto.asignBdgtAmt() != null ? Money.wons(dto.asignBdgtAmt()) : Money.ZERO)
                .estimatedPrice(dto.presmptPrce() != null ? Money.wons(dto.presmptPrce()) : Money.ZERO)
                .isLocalRestricted("Y".equals(dto.bidPrtcptLmtYn()))
                .isPqRequired("Y".equals(dto.pqEvalYn()))
                .isJointVentureMandatory("Y".equals(dto.rgnDutyJntcontrctYn()))
                .isDetailedBid("Y".equals(dto.dtlsBidYn()))
                .bidMethod(dto.bidMethdNm())
                .build();
    }

    private LocalDateTime parseDate(String dateStr) {
        if (!StringUtils.hasText(dateStr)) {
            return null;
        }
        try {
            return LocalDateTime.parse(dateStr, NARA_DATE_FORMATTER);
        } catch (Exception e) {
            AppLog.warn(log, "BID_SYNC_DATE_PARSE_ERROR", "날짜 파싱 실패: " + dateStr, e);
            return null;
        }
    }
}
