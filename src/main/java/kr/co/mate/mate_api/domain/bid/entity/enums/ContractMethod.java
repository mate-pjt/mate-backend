package kr.co.mate.mate_api.domain.bid.entity.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ContractMethod {
    GENERAL("일반경쟁"),
    LIMITED("제한경쟁"),
    NOMINATION("지명경쟁"),
    PRIVATE("수의계약");

    private final String description;
}
