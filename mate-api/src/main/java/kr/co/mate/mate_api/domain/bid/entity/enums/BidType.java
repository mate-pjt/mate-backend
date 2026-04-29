package kr.co.mate.mate_api.domain.bid.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum BidType {
    CONSTRUCTION("공사"),
    SERVICE("용역"),
    GOODS("물품");

    private final String description;
}
