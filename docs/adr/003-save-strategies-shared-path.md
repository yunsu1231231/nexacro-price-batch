# ADR-003. 세 저장 전략의 공정한 비교 구조와 변경 식별 규칙

- 상태: 채택 (2026-11-30)
- 관련: SPEC §4.1, §4.2, §6, BR-03, BR-04, T01, T02, T04, T11

## 문제
Baseline A / B / Improved를 비교할 때, 서버 로직(검증·SQL·트랜잭션)이 전략마다 다르면 측정 차이가
"전송 방식"의 차이인지 "구현 품질"의 차이인지 구분할 수 없다.

## 결정
1. **서버 저장 경로는 하나** — `PriceSaveService.save()` (`@Transactional(rollbackFor=Exception.class)`).
   - 같은 `PriceValidator`, 같은 `ProductMapper.updatePrice` SQL, 같은 응답 규격.
   - A는 행 1개짜리 요청을 N번 보낸다 → 요청마다 독립 트랜잭션·독립 커밋.
   - B/Improved는 1회 요청 → 1개 트랜잭션.
   - 전략 간 차이는 **클라이언트가 어떤 행을, 몇 번의 요청으로 보내느냐** 뿐이다.
2. **변경 식별 규칙은 전략 공통**: "제출 가격 ≠ 현재 DB 가격"인 행만 UPDATE한다.
   - B는 전체 행에 대해, Improved는 Nexacro가 `:U`로 보낸 행에 대해 이 비교를 수행한다.
   - 존재 확인을 위해 어차피 `SELECT ... WHERE product_id IN (...)`가 필요하므로, 같은 결과를 변경 식별에 재사용한다.
     B의 추가 비용(IN 목록 크기, 비교 루프)은 `serverMicros`/`sqlSelect`로 별도 기록된다.
   - 원래 가격으로 되돌린 행은 Improved에서도 서버가 건너뛴다(T02 이중 안전장치).
3. **낙관적 잠금(version)**: `UPDATE ... WHERE product_id=? AND version=?`. 영향 행 0 → CONFLICT → 전체 롤백.
   선택 과제(T11)이지만 SQL 공유 원칙상 처음부터 모든 전략에 동일하게 적용했다. 비용: UPDATE당 조건 1개.

## 대안
| 대안 | 기각 이유 |
|---|---|
| B는 RowType/OrgRow로 변경 식별 | 그러면 B ≈ Improved가 되어 "서버가 식별" 시나리오가 사라짐 |
| 전략별 별도 서비스 | 구현 차이가 측정에 섞임 |
| JDBC batch(`rewriteBatchedStatements`) | 측정 대상은 전송 구조. 배치 실행은 세 전략 모두에 같은 영향을 주는 별도 변수. "5번째 UPDATE 후 실패" 실험도 문장 단위 실행이 필요 → 한계로 기록 |

## 결과 및 발견
- 테스트 `b_staleUntouchedRow`: 화면 조회 후 다른 사용자가 **내가 손대지 않은 행**을 바꾸면,
  B는 그 행의 오래된 값을 "변경"으로 식별해 덮어쓰려 하고(version 검사로 차단되어) **배치 전체가 거부**된다.
  Improved는 해당 행을 보내지 않으므로 정상 저장된다. 즉 "전체 전송 + 서버 식별"은 전송량뿐 아니라
  **동시성 측면에서도 불리**하다. version 검사가 없었다면 B는 남의 변경을 조용히 되돌렸을 것이다.
- A와 Improved의 비교는 통신 횟수와 커밋 경계가 **동시에** 다르므로, 시간 차이를 통신 비용만으로 해석하지 않는다.

## 검증
`SaveStrategyIntegrationTest` (실제 MySQL): T01(A/B/Improved), T02, T03, T04(A 부분반영 4건 재현 / B·Improved 0건), T11.
