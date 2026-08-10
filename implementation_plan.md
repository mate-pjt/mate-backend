# MAT-63 공고 첨부파일 저장·미리보기·다운로드 API

```yaml
status: approved
readiness: ready
active_track: MAT-63-bid-notice-attachments
linear_issue: MAT-63
repo: mate-backend
workflow: design
phase: approved
owner: design
baseline: origin/main@c7fef8a
frontend_follow_up: MAT-78
pipeline_issue: MAT-64-canceled-no-code
```

## 0. 한눈에 보는 결정

공고 목록 원문에 이미 포함된 일반 첨부파일 메타데이터를 Backend가 공고 최신 버전과 함께 저장한다. 사용자는 공고 기본 상세와 분리된 section API로 목록을 조회하고, 파일 본문은 Mate에 영구 보관하지 않은 채 요청 시 나라장터에서 받아 고정 크기 버퍼로 스트리밍한다.

```text
기존 BID_NOTICE_LIST 원문
-> ntceSpecFileNm1..10 + ntceSpecDocUrl1..10 검증
-> 최신 공고 반영 여부 확정
-> 실제 insert/update 공고의 첨부파일 whole-set 교체
-> 별도 첨부파일 목록 API
-> attachmentId 기반 미리보기·다운로드 스트리밍
```

핵심 계약은 다음과 같다.

- 대표 공고문을 선택하거나 source payload JSON을 사용자에게 노출하지 않는다.
- 일반 첨부파일은 나라장터 공고 목록 API의 `ntceSpec*1..10`만 대상으로 한다.
- e발주와 혁신장터 등 별도 첨부파일 API는 이번 범위에 포함하지 않는다.
- 원천 URL과 나라장터 인증정보는 외부 응답·로그에 노출하지 않는다.
- 파일 본문은 DB, 객체 저장소, 애플리케이션 메모리, 로컬 디스크에 전체 보관하지 않는다.
- 공고 저장 transaction과 파일 다운로드 transaction을 분리한다.
- PDF, 이미지, HWPX, XLSX는 미리보기를 지원하고 HWP·기타 형식은 다운로드만 지원한다.

## 1. 목적과 비목표

### 1.1 목적

- 공사·물품·용역 공고 원문에 포함된 일반 첨부파일을 공고별 활성 목록으로 저장한다.
- 공고 source version과 첨부파일 목록의 최신성 판단을 하나로 통일한다.
- 기존 공고 상세의 빈 `attachments` 필드를 제거하고 별도 section API를 단일 조회 원천으로 만든다.
- 원천 URL을 숨긴 attachment ID 기반 content API를 제공한다.
- 큰 파일도 JVM heap에 전체 적재하지 않고 사용자에게 스트리밍한다.
- 형식별 미리보기 크기 제한과 SSRF 방어를 적용한다.

### 1.2 비목표

- 파일 본문 사전 다운로드, 영구 저장, 임시 디스크 캐시와 자체 Range 서버
- e발주 첨부파일과 혁신장터 최종제안요청서 수집
- 대표 공고문 자동 선택
- HWP 미리보기와 서버 측 PDF 변환
- OCR, AI 문서 파싱과 추천
- mate-frontend 화면과 HWPX/XLSX viewer 구현
- Pipeline의 신규 API 호출, Task, Processing Job과 readiness 추가

## 2. 확인한 원천 계약

조달청 입찰공고정보서비스 1.2 명세에는 다음 20개 필드만 정의돼 있다.

```text
ntceSpecFileNm1..ntceSpecFileNm10
ntceSpecDocUrl1..ntceSpecDocUrl10
```

2026-08-01부터 2026-08-08까지 공사·물품·용역 각 67건, 총 201건을 실제 조회했다.

```text
검사한 attachment slot: 2,010
파일명과 URL 모두 존재: 586
둘 다 없음: 1,424
파일명만 존재: 0
URL만 존재: 0
```

586개 URL은 모두 다음 형태였다.

```text
scheme: https
host: www.g2b.go.kr
path: /pn/pnp/pnpe/UntyAtchFile/downloadFile.do
```

형식 분포는 PDF 238, HWP 164, HWPX 113, XLSX 54, ZIP 14, XLS 2, ODT 1이었다. 실제 파일에 `Range: bytes=0-0`을 보냈지만 나라장터는 `200 OK` 전체 응답을 반환했고 `Content-Range`, `Accept-Ranges`를 제공하지 않았다. 따라서 이번 범위에서는 Range를 전달하거나 합성하지 않는다.

## 3. DB 계약

기존 `bid_notice_attachments`를 재사용하고 새 Flyway migration에서 다음을 적용한다.

```text
id
bid_notice_id
file_order       1..10
file_name
file_url         내부 전용
created_at
updated_at
deleted_at
```

- `file_order SMALLINT NOT NULL`을 추가한다.
- 활성 첨부파일에 `(bid_notice_id, file_order)` partial unique index를 둔다.
- `file_order BETWEEN 1 AND 10` CHECK를 둔다.
- 파일명은 조달청 명세의 최대 길이에 맞춰 `VARCHAR(400)`으로 확장한다.
- URL은 원문 다운로드 URL 전체를 보존하되 사용자 조회 모델에는 포함하지 않는다.
- `source_type`, MIME, file size, 본문, preview type을 저장하지 않는다.
- 현재 운영 데이터가 없다는 전제에서 기존 attachment backfill은 하지 않는다.

`previewType`은 저장값이 아니라 안전한 파일 확장자 정책으로 계산한다.

```text
.pdf                 -> PDF
.png/.jpg/.jpeg/.webp -> IMAGE
.hwpx                -> HWPX
.xlsx                -> SPREADSHEET
그 밖의 형식          -> NONE
```

## 4. 원문 파싱과 item 실패

공고 목록 parser는 각 정상 item에서 1번부터 10번까지 파일명과 URL을 짝으로 읽는다.

```text
파일명 없음 + URL 없음
-> 해당 slot은 비어 있음

파일명 있음 + URL 있음
-> URL 안전성 검증 후 attachment 준비 결과 생성

한쪽만 존재
-> INVALID_ATTACHMENT_PAIR item failure

URL 계약 위반
-> INVALID_ATTACHMENT_URL item failure
```

한쪽 값을 추측하거나 `첨부파일 N` 같은 임의 이름을 만들지 않는다. 문제 item은 기존 공고 목록 item failure 흐름으로 격리한다.

예를 들어 한 페이지 100건 중 한 공고의 파일명만 존재하면 정상 99건은 저장하고 문제 1건의 raw item과 오류를 실패 행에 보존한다. Job은 `PARTIALLY_PROCESSED`가 된다.

URL 검증은 저장 전 다음 조건을 모두 요구한다.

```text
scheme == https
host == www.g2b.go.kr
path == /pn/pnp/pnpe/UntyAtchFile/downloadFile.do
userinfo 없음
fragment 없음
허용된 query parameter만 존재
```

허용 query key는 `bidPbancNo`, `bidPbancOrd`, `fileSeq`, `fileType`, `prcmBsneSeCd`다. query의 공고번호·차수는 현재 item과 일치하는지 검증하고 `fileSeq`는 양의 원천 파일 식별 순번인지 검증한다. `fileSeq`는 attachment slot 번호와 다른 원천 값일 수 있으므로 `file_order`와 같다고 강제하지 않는다.

## 5. source version과 원자적 목록 교체

준비 단계는 DB transaction 밖에서 수행한다.

```text
원문 JSON 파싱
-> sourceVersionAt 계산
-> 공고 command 생성
-> attachment 0..10개 생성
-> 같은 공고 key·version의 정규화 결과 검산
```

같은 `bidNtceNo + bidNtceOrd + sourceVersionAt`인데 공고 또는 attachment 목록이 다르면 배열 순서로 선택하지 않고 기존 permanent failure 계약으로 중단한다.

finalizer의 짧은 `REQUIRES_NEW` transaction에서는 다음을 수행한다.

```text
현재 processing token으로 Job 잠금
-> 공고 조건부 insert/update
-> 실제 insert/update된 공고 key 확정
-> 해당 공고의 기존 활성 attachment soft delete
-> 새 attachment 목록 batch insert
-> Collection Run 공고 연결과 item failure 저장
-> Job terminal 상태 저장
-> commit
```

- 신규 또는 더 최신인 공고만 attachment 목록을 교체한다.
- 같은 버전과 과거 버전으로 `unchanged`가 된 공고는 attachment도 건드리지 않는다.
- 새 목록이 0건이면 기존 활성 attachment를 모두 soft delete해 정상적인 빈 목록을 표현한다.
- 공고 저장과 attachment 저장 중 하나라도 실패하면 transaction 전체를 rollback한다.
- 최신 공고 반영 key를 추측하지 않도록 `BidNoticeUpsertResult`가 실제 inserted/updated key를 제공한다.
- attachment adapter는 source key를 활성 `bid_notice_id`로 일괄 해석하고 안정된 공고 key·file order 순서로 잠금과 batch write를 수행한다.

## 6. 목록 API

기존 기본 상세에서 `attachments` 필드를 제거한다.

```http
GET /api/v1/bid-notices/{bidNoticeId}/attachments
```

응답은 기존 `CommonResponse`를 사용한다.

```json
{
  "isSuccess": true,
  "data": {
    "bidNoticeId": 42,
    "attachments": [
      {
        "attachmentId": 51,
        "fileOrder": 1,
        "fileName": "입찰공고서.pdf",
        "previewType": "PDF"
      }
    ]
  }
}
```

- 활성 공고와 활성 attachment만 조회한다.
- 결과는 `fileOrder`, `attachmentId` 순으로 안정 정렬한다.
- 0건은 정상 빈 배열이다.
- 공고 하나의 활성 일반 첨부파일은 최대 10개이므로 pagination을 만들지 않는다.
- 원천 `fileUrl`은 응답하지 않는다.

## 7. Content API

파일 본문은 하나의 resource에서 disposition만 선택한다.

```http
GET /api/v1/bid-notices/{bidNoticeId}/attachments/{attachmentId}/content?disposition=inline
GET /api/v1/bid-notices/{bidNoticeId}/attachments/{attachmentId}/content?disposition=attachment
```

- `disposition`은 `inline`, `attachment`만 허용하고 기본값은 `attachment`다.
- 바이너리 성공 응답은 `CommonResponse`로 감싸지 않는다.
- `bidNoticeId`와 `attachmentId`의 활성 소유 관계를 검증한다.
- `inline`은 `previewType != NONE`인 파일만 허용한다.
- 응답의 `Content-Type`, `Content-Disposition`, 파일명은 Backend가 안전하게 다시 구성한다.
- `X-Content-Type-Options: nosniff`를 적용한다.
- 나라장터의 원천 `Content-Disposition`과 `application/octet-stream`을 그대로 전달하지 않는다.

## 8. 스트리밍과 transaction 경계

파일을 `ByteArray`, `readAllBytes()` 또는 일반 JSON body 변환으로 읽지 않는다. 첨부파일 전용 output port와 HTTP adapter는 원천 response stream을 열고 MVC streaming response에 고정 크기 버퍼로 복사한다.

```text
짧은 read-only DB 조회
-> attachment metadata와 URL 확보
-> DB transaction 종료
-> URL 재검증
-> 나라장터 response header 확인
-> 첫 고정 buffer를 미리 읽어 body 시작 전 오류 확인
-> 첫 buffer와 남은 원천 stream을 사용자 output에 순차 복사
-> 사용자 연결 종료 시 원천 stream도 close
```

- 파일 전송 중 DB connection이나 row lock을 유지하지 않는다.
- 원천 응답과 stream의 소유자는 하나의 closeable content resource로 묶는다. MVC streaming callback의 성공·실패·사용자 연결 종료 경로에서 정확히 한 번 닫고, callback 등록 전에 실패하면 생성한 쪽이 즉시 닫는다.
- 원천 요청은 `Accept-Encoding: identity`를 사용하고 예상하지 못한 content encoding을 응답 계약 오류로 거부해 원천 `Content-Length`와 실제 byte 의미가 달라지지 않게 한다.
- 유효한 `Content-Length`를 전달한 경우 실제 전송 byte 수를 세어 종료 시 일치 여부를 검산한다. 전송 시작 뒤 불일치가 발견되면 status를 바꾸지 못하므로 stream을 닫고 실패 로그와 metric으로 남긴다.
- 현재 활성화된 Spring virtual thread 환경을 활용하되, 나라장터와 사용자 HTTP connection이 전송 완료까지 점유된다는 사실은 운영 지표로 관찰한다.
- 나라장터가 Range를 지원하지 않으므로 client Range 요청에도 전체 `200 OK`를 반환하며 `Accept-Ranges`를 광고하지 않는다.
- 서버 디스크·S3 cache와 자체 `206 Partial Content`는 후속 최적화다.

## 9. 미리보기 크기 정책

다운로드에는 애플리케이션 크기 제한을 두지 않고 끝까지 스트리밍한다. `inline` 요청만 원천 `Content-Length`를 body 전송 전에 검증한다.

```text
PDF         50MB
IMAGE       20MB
HWPX        20MB
SPREADSHEET 10MB
```

- 제한값은 configuration properties로 관리하고 시작 시 양수인지 검증한다.
- 고정 buffer 크기는 기본값과 허용 상한을 함께 두어 잘못된 설정이 파일 크기에 비례한 메모리 점유로 바뀌지 않게 한다.
- `Content-Length`가 없거나 잘못됐으면 미리보기를 거부하고 다운로드를 안내한다.
- 크기 초과는 본문을 시작하기 전에 명시적인 API 오류로 반환한다.
- Frontend HWPX/XLSX viewer는 압축 해제 크기, entry 수와 표시 행·열 제한을 별도로 적용한다.
- 목록의 `previewType`은 형식 지원 가능성을 뜻하며 특정 파일의 크기 검사를 미리 수행했다는 뜻이 아니다.

## 10. 오류와 재시도

```text
없는 공고·attachment 또는 소유 관계 불일치 -> 404
미지원 inline 형식                         -> 415
inline Content-Length 확인 불가             -> 422
미리보기 크기 초과                         -> 413
나라장터 timeout                           -> 504
나라장터 4xx/5xx·응답 계약 오류            -> 502
```

- 원천 body가 시작되기 전의 연결·일시 오류만 제한적으로 재시도한다.
- 사용자에게 일부 byte가 전달된 뒤에는 자동 재시도하지 않는다. 같은 response에 처음 byte를 다시 섞으면 파일이 손상되기 때문이다.
- 전송 중 오류가 발생하면 양쪽 stream을 닫고 사용자가 새 요청으로 처음부터 다시 받게 한다.
- redirect를 자동 신뢰하지 않고 상대 `Location`을 현재 URI에 해석한 뒤 매 hop의 scheme·host·path·query를 같은 allowlist로 검증한다. query 중복과 percent-decoding 후 key 충돌도 매 hop 거부한다.
- 로그에는 attachment ID, 공고 ID, 안전한 오류 분류, 전송 byte 수와 elapsed time만 남기고 원천 URL과 query를 남기지 않는다.

## 11. 구현 Slice

### Slice 1: `mat-63-attachment-metadata-section`

DB migration, 원문 attachment pair 검증, 공고 최신성에 결합된 whole-set 저장, 기존 상세 필드 제거와 목록 section API까지 완성한다.

이 Slice가 끝나면 새 공고와 변경 공고의 일반 첨부파일 목록을 독립 API로 조회할 수 있다. 구식 빈 필드와 새 API가 동시에 원천이 되는 상태를 남기지 않는다.

### Slice 2: `mat-63-attachment-content-streaming`

attachmentId 기반 URL 조회, SSRF 방어, 형식·크기 정책, inline/attachment 응답과 고정 버퍼 스트리밍을 완성한다.

이 Slice가 끝나면 Frontend가 raw 나라장터 URL 없이 지원 형식의 미리보기와 모든 파일 다운로드를 연결할 수 있다.

두 Slice는 각각 컴파일되고 Spring context가 시작되는 상태로 종료한다. Slice 1에서 미완성 content endpoint나 가짜 bean을 노출하지 않는다.

## 12. 변경 예상 영역

- Flyway migration과 jOOQ 생성 모델
- 공고 목록 parser, prepared aggregate와 source-version consolidation
- `BidNoticeUpsertResult`의 실제 applied key 계약
- attachment persistence port/adapter와 batch whole-set replacement
- 공고 목록 Job finalizer transaction
- 기본 공고 상세 result/response/mapper
- attachment section controller/use case/read adapter
- attachment content controller와 전용 streaming client/adapter
- attachment URL, preview type, disposition과 configuration properties
- 기존 보안 config의 공개 공고 GET 계약 정합성

## 13. 구현 검증

구현 workflow에서는 Flyway와 jOOQ 정합성, Kotlin 컴파일, Spring context, 기존 공고 source-version·Job token·Collection Run transaction 회귀, HTTP endpoint 로드, 스트림이 전체 body buffering API를 사용하지 않는지와 저장소 형식 검사를 확인한다. 구체적인 테스트 시나리오와 테스트 매트릭스는 이 계획에서 선결하지 않는다.

## 14. Cross-repo와 배포 순서

Pipeline은 기존 BID_NOTICE_LIST 원문 전체를 이미 Backend에 전달하므로 MAT-64의 신규 구현은 없다. Backend MAT-63만 먼저 배포해도 기존 Pipeline 원문으로 attachment 저장이 시작된다.

Frontend 후속 이슈는 MAT-63 목록·content 계약에 의존한다.

```text
Backend MAT-63 배포
-> Frontend attachment section 연결
-> PDF/IMAGE/HWPX/XLSX viewer 활성화
```

HWPX와 XLSX preview는 Frontend가 원본 byte를 받아 해석하는 기능이다. Backend의 `inline`은 안전한 content 전달과 크기 gate를 담당하고 문서 렌더링을 담당하지 않는다.

## 15. 문서화 후속

구현·test·review·inspect가 끝난 뒤 다음 내용을 블로그 글로 정리한다.

- 파일 전체 응답과 전체 메모리 buffering이 다른 이유
- 고정 크기 buffer streaming과 transaction/connection 경계
- 나라장터 Range 미지원 실측과 cache·206을 MVP에서 제외한 판단
- SSRF allowlist와 redirect 재검증
- HWPX/XLSX 브라우저 미리보기의 메모리·압축 해제 제한
- 전송 시작 전 실패와 전송 중 실패의 서로 다른 재시도 정책

실제 구현 코드, 검증 결과와 운영 지표를 근거로 작성하고 설계 단계의 추측을 완료 사례처럼 표현하지 않는다.
