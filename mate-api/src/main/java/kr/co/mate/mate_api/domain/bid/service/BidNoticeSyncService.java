package kr.co.mate.mate_api.domain.bid.service;

import kr.co.mate.mate_api.domain.bid.entity.BidNotice;
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus;
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType;
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeBulkRepository;
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeRepository;
import kr.co.mate.mate_api.domain.bid.usecase.BidNoticeSyncUseCase;
import kr.co.mate.mate_api.domain.bid.vo.Money;
import kr.co.mate.mate_api.global.client.nara.NaraMarketClient;
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidNoticeDto;
import kr.co.mate.mate_api.global.logging.AppLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class BidNoticeSyncService implements BidNoticeSyncUseCase {

    private final NaraMarketClient naraMarketClient;
    private final BidNoticeRepository bidNoticeRepository;
    private final BidNoticeBulkRepository bidNoticeBulkRepository;
    private final TransactionTemplate transactionTemplate;

    private static final DateTimeFormatter NARA_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    public void syncNotices(LocalDateTime from, LocalDateTime to) {
        String inqryBgnDt = from.format(DateTimeFormatter.ofPattern("yyyyMMddHHmm"));
        String inqryEndDt = to.format(DateTimeFormatter.ofPattern("yyyyMMddHHmm"));

        AppLog.info(log, "BID_SYNC_START", "입찰공고 동기화 시작: " + inqryBgnDt + " ~ " + inqryEndDt);

        int pageNo = 1;
        int savedCount = 0;
        int updatedCount = 0;
        boolean hasMoreData = true;

        while (hasMoreData) {
            // 외부 API 호출은 트랜잭션 밖에서 수행 (DB 커넥션 점유 방지)
            List<NaraBidNoticeDto> dtos = naraMarketClient.getBidNotices("1", inqryBgnDt, inqryEndDt, pageNo);
            
            if (dtos.isEmpty()) {
                hasMoreData = false;
                continue;
            }

            // 페이지 단위 트랜잭션: DB 커넥션은 이 블록 안에서만 잡고 즉시 반환
            final int currentSavedCount = savedCount;
            final int currentUpdatedCount = updatedCount;
            int[] counts = transactionTemplate.execute(status -> {
                List<String> bidNtceNos = dtos.stream().map(NaraBidNoticeDto::bidNtceNo).toList();
                Map<String, BidNotice> existingNotices = bidNoticeRepository.findByBidNtceNoIn(bidNtceNos).stream()
                        .collect(Collectors.toMap(BidNotice::getBidNtceNo, Function.identity()));

                List<BidNotice> newNotices = new ArrayList<>();
                int updated = 0;

                for (NaraBidNoticeDto dto : dtos) {
                    BidNotice mappedNotice = mapToEntity(dto);
                    BidNotice existing = existingNotices.get(dto.bidNtceNo());
                    
                    if (existing != null) {
                        existing.update(mappedNotice);
                        updated++; // JPA Dirty Checking에 의해 자동 업데이트
                    } else {
                        newNotices.add(mappedNotice);
                    }
                }

                if (!newNotices.isEmpty()) {
                    bidNoticeBulkRepository.bulkInsert(newNotices);
                }

                return new int[]{newNotices.size(), updated};
            });

            if (counts != null) {
                savedCount += counts[0];
                updatedCount += counts[1];
            }
            
            pageNo++;
        }

        AppLog.info(log, "BID_SYNC_END", "입찰공고 동기화 완료: 신규 " + savedCount + "건, 업데이트 " + updatedCount + "건 (페이지 " + (pageNo - 1) + "까지)");
    }

    private BidNotice mapToEntity(NaraBidNoticeDto dto) {
        return BidNotice.builder()
                .bidNtceNo(dto.bidNtceNo())
                .bidNtceOrd(dto.bidNtceOrd())
                .noticeName(dto.bidNtceNm())
                .bidType(BidType.CONSTRUCTION)
                .status(BidNoticeStatus.NORMAL)
                .bidBeginDate(parseDate(dto.bidBeginDt()))
                .bidEndDate(parseDate(dto.bidClseDt()))
                .openDate(parseDate(dto.opengDt()))
                .orderAgencyName(dto.ntceInsttNm())
                .demandAgencyName(dto.dminsttNm())
                .orderingRegionName(dto.rgnDutyJntcontrctYn() != null ? "기타(API 추가조회 필요)" : null)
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
