-- 운영 재검토 후 새 거절은 새 이의제기 기회를 갖는다. 과거 연락은 삭제하거나 덮어쓰지 않는다.
-- 같은 거절의 중복 접수는 회사→case 잠금과 REJECTED/revision 조건부 전이가 차단하고,
-- 과거 요청 재시도는 actor_account_id + idempotency_key UNIQUE로 기존 연락에 연결한다.
DROP INDEX uq_company_merge_contacts_case_appeal;
