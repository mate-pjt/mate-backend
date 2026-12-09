---
# 렌즈 형식 v1. 앞머리 형식과 본문 절은 transaction-concurrency.md 머리 주석과 같다.
name: 외부 호출 경계
version: 1
category: error_handling
triggers:
  paths: ["mate-api/src/main/**/adapter/out/http/**", "mate-api/src/main/**/adapter/out/nara/**",
          "mate-api/src/main/**/adapter/out/airflow/**", "mate-api/src/main/**/adapter/out/ocr/**",
          "mate-api/src/main/**/adapter/out/storage/**", "mate-api/src/main/**/adapter/out/mail/**",
          "mate-api/src/main/**/global/config/*Http*", "mate-api/src/main/**/global/config/RestClientConfig.kt"]
  added_lines: ["RestClient", "RestTemplate", "HttpClient", "\.retrieve\(", "\.exchange\(", "[Tt]imeout",
                "[Rr]etry", "S3Client", "S3Presigner", "SesClient", "Instant\.now\(", "redirectUri"]
---
## 고르는 기준

Backend가 밖(나라장터, 국세청, Google·네이버 OAuth, Airflow, OCR, S3, SES·SMTP)을 부르는 코드를 더하거나 바꾸면 고른다.
- 규칙이 못 잡는 예:
  - application service가 트랜잭션 안에서 외부 port를 새로 부르게 된 변경(adapter는 그대로).
  - 외부 응답 필드 해석·정규화가 service나 mapper로 옮겨진 변경.
  - 설정 클래스(`*Properties`)의 기본 주소·timeout·재시도 값 변경.
- 고르지 않는다: 외부 호출 없는 내부 조회, 테스트 대역 서버만 바뀐 변경.

## 2차 점검

- 외부 호출이 DB 트랜잭션·행 잠금 안에서 일어나지 않는가(03_layer_rules.md: 외부 API는 트랜잭션 밖).
- timeout이 정해져 있는가(공용 `RestClientConfig` 연결 10초·읽기 30초를 쓰는지, 따로 정하면 그 이유).
- 실패를 나눴는가: 일시 오류(재시도 상태)와 영구 오류(같은 입력이면 또 실패)를 구분하고, 각각 실패 응답·재시도 상태·영구 실패 상태 중 하나로 끝나는가(04_exception_logging.md).
- 재시도·재처리가 중복 효과(메일 두 번, 중복 저장)를 만들지 않는가. request key·멱등 처리가 있는가(06_api_naming.md).
- 외부 계약(주소, 파라미터, 응답 필드)을 공식 문서나 실제 응답과 대조했는가. 대역 서버로만 확인했으면 그 사실을 사람에게 넘긴다.
- 토큰 만료 같은 시각 비교는 주입된 `Clock`을 쓰는가(05_infra.md).
- 설정 기본값(`redirectUri` 등)이 실제 요청에 들어가는지 테스트하는가. timeout·재시도·실패 분류를 대역(fake transport)으로 재현하는 테스트가 있는가(07_testing.md "외부 client").
- 로그에 토큰·서명 URL·원문 payload를 남기지 않는가.

## 근거

- 지난 지적(외부 호출 adapter·설정): #175 G2(네이버 OIDC 주소를 대역 서버로만 검증, 사용자에게 물음), #175 nit(`Instant.now()` 대신 `Clock`, 고침),
  #175 test_gap(`enabled=true`일 때 설정 검증 테스트 없음, 고침), #184 test_gap(`redirectUri` 기본값이 요청에 들어가는지, 고침),
  #182 G1·C1·nit(S3 서명 URL 크기·유효 시간, 고침).
- 규칙: .agents/rules/03_layer_rules.md(외부 API는 트랜잭션 밖), 04_exception_logging.md(일시·영구 오류 구분), 07_testing.md(외부 client: timeout, retry, 멱등성).
- 코드: 외부 HTTP client 12개 파일(`adapter/out/http`, `nara`, `airflow`, `ocr`), 공용 `global/config/RestClientConfig.kt`.
- 지난 지적 수는 다른 렌즈보다 적다(7건). 사용자 결정(외부 호출 = 네트워크 경계를 따로 본다)과 규칙에 근거해 둔다.
