# ADR-004. 실패 분류(txState)와 멱등성 키

- 상태: 채택 (2026-11-30)
- 관련: SPEC §4.3, BR-05, T05, T10

## 문제
저장 실패에는 두 종류가 있다.
1. 서버가 **롤백을 확신**하는 실패 (검증 오류, 충돌, 서비스 내부 예외) → 재시도 안전.
2. 결과를 **알 수 없는** 실패 (네트워크 단절, 타임아웃, 커밋 이후 응답 유실, 커밋 중 오류) → 무조건 재시도하면 이중 반영 위험.

## 결정
- 응답 Parameter `txState` = `COMMITTED | NOTHING_TO_COMMIT | ROLLED_BACK | NOT_STARTED | UNKNOWN`.
  - 서버가 정상 응답을 쓰지 못한 경우(HTTP 오류·응답 없음)는 클라이언트가 `UNKNOWN`으로 간주.
- ErrorCode는 Nexacro 규칙을 따른다: `>=0` 성공, `<0` 실패. 실패 시 Nexacro는 입력 Dataset 상태를 확정하지 않는다
  (공식 문서 Dataset XML Format). → **실패 시 RowType과 입력값이 보존**된다는 것이 BR-05의 1차 근거(런타임 검증 필요).
- 클라이언트는 저장 시작 시 UUID `requestId`를 만들어 보낸다. 서버는 같은 트랜잭션에서 `save_request`에 INSERT한다.
  - "save_request에 행이 있다" ⇔ "그 배치가 커밋되었다".
  - 같은 키로 재전송하면 `ALREADY_APPLIED` (UPDATE 0건)를 반환한다.
  - `POST /save/status`는 `READ COMMITTED + SELECT ... FOR SHARE`로 조회한다. 진행 중인 트랜잭션이 같은 키를 INSERT했다면
    그 트랜잭션이 끝날 때까지 대기하므로, 응답이 "아직 모름"이 아니라 확정값이 된다.
- 실패 후 같은 내용으로 재시도할 때는 **같은 requestId를 재사용**하고, 사용자가 값을 다시 고치면 새 키를 발급한다.

## 대안
| 대안 | 판단 |
|---|---|
| 실패 시 무조건 재조회 | 입력 유실 (SPEC 4.3 가설) — 비교 실험 대상 |
| 재조회로 가격 비교해 반영 여부 추정 | 다른 사용자의 변경과 구분 불가, 부분 상태 판단 불가 |
| 멱등성 키 (채택) | 테이블 1개 + INSERT 1회 비용. 키 보관 기간 정책 필요(현재 미구현 → 한계) |

## 개정: 요청 내용 지문 (2026-11-30, 독립 리뷰 반영)
독립 리뷰(별도 에이전트)가 다음 결함을 찾았다: 불확실 상태에서 사용자가 값을 더 고치고 같은 키로 재전송하면,
서버는 키만 보고 `ALREADY_APPLIED`를 돌려주고 클라이언트는 성공으로 처리해 **새 수정값이 조용히 유실**된다.
- 변경: `save_request.payload_hash` = (productId, price, version)을 상품코드 순으로 정렬한 SHA-256.
  - 같은 키 + 같은 내용 → `ALREADY_APPLIED` (행 순서 무관)
  - 같은 키 + 다른 내용 → `-104 KEY_REUSED`, `txState=NOT_STARTED`, 아무것도 반영하지 않음 → 클라이언트는 재조회 안내
- 효과: 클라이언트 키 규칙이 단순해졌다 — "확정 성공(또는 재조회 성공, -104) 전까지 키 유지". 검증 실패 뒤 값을 고쳐
  같은 키로 재시도해도 안전하고(키가 DB에 없으므로), 원래 요청이 뒤늦게 커밋되는 경우에도 재시도가 중복 반영되지 않는다.
- 검증: `t10_keyReusedWithDifferentContent`, `t05_sameKeyAfterValidationFailure`.

## 남은 한계
- status가 `NOT_FOUND`를 돌려준 뒤 원래 요청이 아직 서버 앞단(큐)에 있다가 늦게 커밋될 수 있다. 이때 같은 키 재시도는
  안전(중복 반영 없음)하지만, 화면의 "반영되지 않았습니다" 안내는 사후적으로 틀릴 수 있다.

## 구현상 주의 (실제로 고친 설계 결함)
사전 확인을 `FOR SHARE`로 하면 REPEATABLE READ에서 없는 키에 갭 락이 걸려, 서로 다른 키를 INSERT하는 동시 요청끼리
데드락이 날 수 있다. 사전 확인은 일반 SELECT로, 동시 중복은 PK 중복 예외로 처리했다.

## 검증
`t10_lostResponse`: 커밋 후 응답 유실(502, 빈 본문) → status=COMMITTED(3건) → 같은 키 재전송 시 ALREADY_APPLIED, UPDATE 0건, DB 무변화.
`t04_changed_rollback`: 롤백된 키는 save_request에 남지 않아 같은 키로 재시도 성공.
화면(Nexacro) 측 동작: **미검증**.
