package kr.co.mate.mate_api.domain.bid.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum BidNoticeStatus {
    NORMAL("일반"),
    MODIFIED("변경"),
    CANCELLED("취소"),
    REBID("재입찰");

    private final String description;
}
