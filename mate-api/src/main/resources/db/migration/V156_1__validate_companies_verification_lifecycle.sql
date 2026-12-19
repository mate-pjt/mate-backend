-- 제약 교체에 필요한 테이블 잠금을 먼저 해제한 뒤 기존 회사의 인증 조건을 검사한다.
ALTER TABLE companies VALIDATE CONSTRAINT chk_companies_verification_lifecycle;
