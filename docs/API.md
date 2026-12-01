# API 규격 (PlatformXML over HTTP POST)

모든 요청/응답 본문은 Nexacro N PlatformXML(`Content-Type: text/xml; charset=UTF-8`, ADR-001).
요청 파라미터는 XML `<Parameters>` 또는 쿼리 문자열 어느 쪽이든 읽는다 (Nexacro `strArgument`).

## 공통 응답 Parameters
| id | 의미 |
|---|---|
| `ErrorCode` | `0` 성공. 음수 = 실패 (아래 코드). Nexacro는 `>=0`일 때만 입력 Dataset의 RowType을 확정한다 |
| `ErrorMsg` | 실패 시 `TX=<txState>|<사용자 메시지>` 형식. 접두어가 없으면 클라이언트는 `UNKNOWN`으로 취급 |
| `txState` | `COMMITTED` / `NOTHING_TO_COMMIT` / `ROLLED_BACK` / `NOT_STARTED` / `UNKNOWN` |
| `requestBytes` | 서버가 받은 요청 본문 바이트 수 (비압축, HTTP 헤더 제외) |
| `sqlSelect`/`sqlUpdate`/`sqlInsert` | 이 요청에서 JDBC로 실행된 문장 수 (MyBatis StatementHandler 계층) |
| `serverMicros` | 컨트롤러 진입~응답 직렬화 전 서버 처리 시간(µs) |

## 오류 코드
| ErrorCode | 의미 | txState | 재시도 |
|---:|---|---|---|
| -101 | 검증 실패 (BR-08). `ds_error`에 행별 사유 | ROLLED_BACK | 값 수정 후 |
| -102 | 버전 충돌 (다른 사용자가 먼저 변경) | ROLLED_BACK | 재조회 후 |
| -103 | 장애 재현 테스트 (dev/test 프로파일 전용) | ROLLED_BACK | 가능 |
| -109 | 요청 형식 오류 | NOT_STARTED | 수정 필요 |
| -199 | 예기치 않은 서버 오류 (커밋 중 오류 가능) | UNKNOWN | `save/status` 확인 후 |
| (HTTP 오류/응답 없음) | 통신 실패 | UNKNOWN (클라이언트 판단) | `save/status` 확인 또는 같은 requestId로 재전송 |

## 엔드포인트
### `POST /api/products/search` (BR-01)
- 입력 파라미터: `productName`(부분 일치), `category`(일치), `limit`(선택)
- 출력: `ds_product(productId, productName, category, orgPrice, price, version)`. `orgPrice`는 조회 시점 가격(표시용), `price`는 편집 대상.

### `POST /api/products/save/single` — Baseline A
- 입력 Dataset `input`: **정확히 1행**. 파라미터 `requestId`, `seq`(이번 행 이전에 보낸 행 수; 장애 재현 서수 계산용)
- 요청 1건 = 트랜잭션 1개 = 커밋 1회.

### `POST /api/products/save/all` — Baseline B
- 입력 Dataset `input`: 조회된 **전체 행** (`ds_product:A`). 서버가 DB 현재가와 비교해 변경 행을 식별.

### `POST /api/products/save/changed` — Improved
- 입력 Dataset `input`: Nexacro가 수정 상태로 표시한 행만 (`ds_product:U`).

#### 저장 공통
- 파라미터: `requestId` (멱등성 키, 권장), dev 전용 `failAt`(N번째 UPDATE 직후 예외), `dropResponse=true`(커밋 후 502 빈 응답)
- insert/delete 행은 거부(-109). 가격 이외 컬럼은 갱신하지 않는다(BR-02).
- 성공 출력 `ds_result(txState, outcome, received, changed, updated, skipped, requestBytes, sqlSelect, sqlUpdate, sqlInsert, serverMicros)`
  - `received` 받은 행, `changed` DB와 가격이 다른 행(= UPDATE 대상), `updated` 실제 갱신 행, `skipped = received - changed`
  - `outcome`: `APPLIED` / `NO_CHANGE` / `ALREADY_APPLIED`(같은 requestId가 이미 커밋됨, UPDATE 0건)

### `POST /api/products/save/status` (T10)
- 파라미터 `requestId` → `ds_status(requestId, requestState=COMMITTED|NOT_FOUND, updated)`.
- 진행 중인 같은 키의 트랜잭션이 있으면 끝날 때까지 기다린 뒤 답한다(ADR-004).

### `POST /api/dev/reset` (dev/test/bench 프로파일 전용)
- 파라미터 `n` → 결정적 시드 n건으로 초기화.
