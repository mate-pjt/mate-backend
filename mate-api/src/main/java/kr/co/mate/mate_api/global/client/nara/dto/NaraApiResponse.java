package kr.co.mate.mate_api.global.client.nara.dto;

import java.util.List;

public record NaraApiResponse<T>(
        Response<T> response
) {
    public record Response<T>(
            Header header,
            Body<T> body
    ) {}

    public record Header(
            String resultCode,
            String resultMsg
    ) {
        public boolean isSuccess() {
            return "00".equals(resultCode);
        }
    }

    public record Body<T>(
            List<T> items,
            int numOfRows,
            int pageNo,
            int totalCount
    ) {}
}
