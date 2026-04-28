package kr.co.mate.mate_api.domain.common.vo;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 대한민국 사업자등록번호 Value Object.
 * <p>
 * 저장 형태: 하이픈 제거된 10자리 숫자 (예: "1234567890")
 * 표시 형태: "123-45-67890" (formatted() 메서드)
 * <p>
 * 생성 시 자동으로 하이픈 제거 + 형식 검증 + 대한민국 사업자번호 검증(Modulus 10) 수행.
 */
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BusinessNumber {

    private static final Pattern DIGITS_ONLY = Pattern.compile("\\d{10}");
    private static final int[] WEIGHTS = {1, 3, 7, 1, 3, 7, 1, 3, 5};

    @Column(name = "business_number", nullable = false, unique = true, length = 10)
    private String value;

    private BusinessNumber(String value) {
        this.value = value;
    }

    /**
     * 사업자등록번호를 생성합니다.
     * 하이픈이 포함되어 있어도 자동으로 제거하며, 10자리 숫자 형식 및 Modulus 10 검증을 수행합니다.
     *
     * @param rawValue 사업자등록번호 원시값 (예: "123-45-67890" 또는 "1234567890")
     * @return BusinessNumber 인스턴스
     * @throws IllegalArgumentException 형식이 올바르지 않거나 Modulus 10 검증 실패 시
     */
    public static BusinessNumber of(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            throw new IllegalArgumentException("사업자등록번호는 필수입니다.");
        }

        String stripped = rawValue.replaceAll("-", "");

        if (!DIGITS_ONLY.matcher(stripped).matches()) {
            throw new IllegalArgumentException("사업자등록번호는 10자리 숫자여야 합니다: " + rawValue);
        }

        if (!passModulus10(stripped)) {
            throw new IllegalArgumentException("유효하지 않은 사업자등록번호입니다: " + rawValue);
        }

        return new BusinessNumber(stripped);
    }

    /**
     * 화면 표시용 포맷 (예: "123-45-67890")
     */
    public String formatted() {
        return value.substring(0, 3) + "-" + value.substring(3, 5) + "-" + value.substring(5);
    }

    /**
     * 대한민국 사업자등록번호 Modulus 10 검증 알고리즘.
     */
    private static boolean passModulus10(String number) {
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += (number.charAt(i) - '0') * WEIGHTS[i];
        }
        sum += ((number.charAt(8) - '0') * 5) / 10;
        int remainder = (10 - (sum % 10)) % 10;
        return remainder == (number.charAt(9) - '0');
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        BusinessNumber that = (BusinessNumber) o;
        return Objects.equals(value, that.value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(value);
    }

    @Override
    public String toString() {
        return formatted();
    }
}
