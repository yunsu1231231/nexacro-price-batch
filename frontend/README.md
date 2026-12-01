# Frontend — Nexacro N 화면

`nexacro/Base/frmPriceBatch.xfdl` 한 화면에 조회, Grid 가격 수정, 저장(3가지 전략), 실패 처리, 화면 성능 측정이 들어 있다.
Nexacro N Studio V24(24.0.0.1100)에서 실행해 확인했다. 결과는 [TEST_REPORT](../docs/TEST_REPORT.md)를 참고한다.

## 화면 구성
| 영역 | 내용 |
|---|---|
| 검색 | 상품명(부분 일치), 카테고리 → [조회] (BR-01) |
| Grid | 상품코드·상품명·카테고리(읽기 전용), 기존 가격, **수정 가격(편집)**, 버전 |
| 변경 상태 | Dataset 내장 기능(`getRowType` + `getOrgColumn`) 기준: 수정 / 원복 / 반영됨(개별) |
| 직접비교 | 서버가 준 조회 시점 가격(`orgPrice`)과 직접 비교. 내장 방식과 나란히 관찰하기 위한 열 |
| [저장] | 진행 중 버튼·Grid 비활성(BR-07). 성공이 확인된 뒤에만 `applyChange()` 후 재조회 |
| [변경 취소] / 재조회 / 종료 | 미저장 변경이 있으면 확인창 (BR-06) |
| [상태 진단] | 변경 행의 RowType, `getOrgColumn` 값을 출력 (런타임 동작 확인용) |
| [저장 상태 확인] | 응답이 유실된 저장의 반영 여부를 서버에 조회 (T10) |
| 개발/테스트 영역 | 저장 전략 선택(Improved / B / A), 장애 재현(N번째 갱신 직후 실패, 커밋 후 응답 유실), 화면 성능 측정. 서버가 `dev` 프로파일일 때만 동작 |

## 저장 전략별 전송 방식
| 전략 | `transaction()` 입력 | 요청 수 |
|---|---|---|
| Improved | `input=ds_product:U` (수정 행만) | 1 |
| Baseline B | `input=ds_product:A` (전체 행) | 1 |
| Baseline A | 수정 행을 1행 Dataset에 복사해 `:A`로 순차 전송, 실패 시 중단 | 수정 행 수 |

실패 응답의 `ErrorMsg`는 `TX=<상태>|메시지` 형식이다. 상태 접두어가 없는 실패(통신 오류)는 "불확실"로 처리하고, 상태를 조회한 뒤 재시도한다 ([ADR-004](../docs/adr/004-failure-classification-idempotency.md)).

## 실행 방법
1. 서버 실행 (저장소 루트):
   ```bash
   ./database/localdb.sh start
   cd backend && ./mvnw -q -DskipTests package && java -jar target/price-batch-0.1.0.jar --spring.profiles.active=dev
   ```
2. Nexacro N Studio V24에서 새 프로젝트를 만들고, `Base` 폴더에 `nexacro/Base/frmPriceBatch.xfdl`을 추가한다.
3. TypeDefinition → Services에 서버를 등록한다: PrefixID `svc`, Type `JSP`, URL `http://127.0.0.1:8080/`
4. Application의 ChildFrame `formurl`을 `Base::frmPriceBatch.xfdl`로, MainFrame `height`를 820 정도로 지정한다.
5. Quick View(F6)로 실행한다.

서버 CORS는 localhost / 127.0.0.1 출처만 허용한다. 프로젝트 골격 파일(`.xprj`, `typedefinition.xml`)은 Studio 버전마다 생성 내용이 달라 저장소에 넣지 않았다.
