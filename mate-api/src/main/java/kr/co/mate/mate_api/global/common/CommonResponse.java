package kr.co.mate.mate_api.global.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;

@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class CommonResponse<T> {
    private final boolean success;
    private final T data;
    private final String code;
    private final String message;
    private final String traceId;

    private CommonResponse(boolean success, T data, String code, String message, String traceId) {
        this.success = success;
        this.data = data;
        this.code = code;
        this.message = message;
        this.traceId = traceId;
    }

    public static <T> CommonResponse<T> success(T data) {
        return new CommonResponse<>(true, data, null, null, null);
    }

    public static CommonResponse<Void> success() {
        return new CommonResponse<>(true, null, null, null, null);
    }

    public static <T> CommonResponse<T> fail(String code, String message, String traceId) {
        return new CommonResponse<>(false, null, code, message, traceId);
    }
}
