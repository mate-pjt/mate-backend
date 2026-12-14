-- 평가액을 모르는 등록자의 답변도 금액이 필요한 시공능력평가와 별개로 보존한다.
ALTER TABLE companies ADD COLUMN registration_representative_license BOOLEAN;

COMMENT ON COLUMN companies.registration_representative_license IS
    '회사 등록 시 평가액 없이 답한 대표 면허 보유 여부. null이면 별도 답변 없음';
