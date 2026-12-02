# Nexacro 기반 상품가격 일괄 변경 시스템

유통 기업의 할인 행사 전에 상품 담당자가 여러 상품의 판매가를 한 번에 바꾸는 **가상의 업무**를 Nexacro N + Spring Boot로 구현했다.
그리고 저장 방식 세 가지(건별 / 전체 전송 / 변경분만 전송)를 같은 조건에서 비교·검증했다.
실제 기업 시스템이나 현업 데이터는 사용하지 않았다. 요구사항: [docs/SPEC.md](docs/SPEC.md)

![저장 실패 후에도 수정값과 변경 상태가 유지된 화면](screenshots/03-improved-forced-failure-rollback.png)

## 무엇을 탐구했나
| 질문 | 방법 | 결론 |
|---|---|---|
| 바뀐 상품만 어떻게 효율적으로 저장할까 | 건별 저장(A) · 전체 전송(B) · 변경분만 전송(Improved)을 **같은 서버 저장 경로**로 구현해 비교 | 변경 비율이 낮을수록 Improved가 유리. 전부 바뀌면 차이 없음 |
| 저장 도중 실패하면 데이터가 어떻게 되나 | 10건 중 5번째 갱신 직후 장애를 재현하고, 별도 커넥션으로 DB 확인 | A는 4건만 반영되어 남음. 일괄 트랜잭션은 0건(전체 롤백) |
| 실패 후 사용자가 다시 입력해야 하나 | 실패 유형을 "롤백 확정"과 "결과 불명(응답 유실)"으로 구분, 멱등성 키로 재시도 | 수정값 유실 0건, 응답 유실 시 중복 반영 0건 |

## 화면 검증 (Nexacro N V24 실제 실행)
| 장면 | 확인한 것 |
|---|---|
| ![](screenshots/01-edit-rowtype-diagnosis.png) | **가격 수정 → 상태 진단**: 수정 행은 `rowType=4`(UPDATE), `getOrgColumn`은 조회 시점 가격을 돌려준다. Dataset 내장 상태로 변경 행을 식별할 수 있음을 런타임에서 확인 |
| ![](screenshots/02-save-success-requery.png) | **3건 저장 → 자동 재조회**: 변경 상태가 확정되고 버전이 0 → 1로 갱신. 화면과 DB 일치 |
| ![](screenshots/03-improved-forced-failure-rollback.png) | **Improved, 5번째 갱신 직후 장애**: 서버 전체 롤백(`ROLLED_BACK`). 10건의 수정값과 "수정" 상태가 그대로 남아 같은 내용으로 재시도해 성공 |
| ![](screenshots/04-baselineA-partial-commit.png) | **Baseline A, 같은 장애**: 4건은 이미 개별 커밋되어 DB에 남고(반영됨), 6건만 수정 상태. 건별 커밋의 부분 반영 문제 재현 |
| ![](screenshots/05-lost-response-status-confirmed.png) | **커밋 후 응답 유실**: 화면은 "불확실" 상태로 전환한 뒤 서버에 반영 여부를 조회했다. 반영 확인된 1건만 확정하고 나머지 3건 수정값은 유지 |

각 장면의 DB 상태는 화면과 따로 조회해 일치함을 확인했다. 다른 시나리오 결과는 [docs/TEST_REPORT.md](docs/TEST_REPORT.md)에 있다.

## 성능 비교 (서버 단독 벤치마크, 30회 중앙값)
| 시나리오 | 조회/수정 | A 건별 | B 전체 | Improved | 요청 Body (B → Improved) |
|---|---|---:|---:|---:|---:|
| S2 | 1,000 / 10 | 101.8 ms | 41.6 ms | **17.3 ms** | 211,300 B → 4,954 B |
| S4 | 10,000 / 100 | 849.9 ms | 350.9 ms | **86.3 ms** | 2,107,738 B → 44,454 B |
| S6 | 1,000 / 1,000 | 14,635.3 ms | 659.2 ms | **642.5 ms** | 거의 같음 |

- Improved는 A 대비 요청 수 90\~99.9%, 시간 81\~96% 감소. 단 A와의 차이에는 **요청 수와 커밋 횟수가 함께** 섞여 있다.
- B 대비 이점은 변경 비율에 반비례한다: 1% 변경에서 58\~75%, 10%에서 17\~35%, 100%에서 차이 없음.
- 레코드 감소율과 바이트 감소율은 다르다(S1: 레코드 −90%, 바이트 −79%). 수정 행에는 원본값(OrgRow)이 함께 실리기 때문이다.
- UPDATE 수는 세 방식 모두 같다. 요청 수 감소가 SQL 감소로 이어지지 않았다.
- 측정 중 MySQL 드라이버가 쓰기마다 숨은 `SELECT @@session.transaction_read_only`를 보내는 것을 발견했다.
  설정 변경으로 제거해 일괄 저장이 20~30% 빨라졌다 ([ADR-005](docs/adr/005-jdbc-local-session-state.md)).
- 540회 측정 모두 성공, DB 검증 불일치 0건. 같은 PC(루프백)에서 측정했으며 Nexacro 화면 측정과는 별개다.
  해석과 한계: [benchmark/REPORT.md](benchmark/REPORT.md)

## 주요 설계
- **공정한 비교**: 세 전략이 하나의 `@Transactional` 저장 서비스, 같은 검증, 같은 UPDATE SQL을 쓴다. 차이는 "어떤 행을 몇 번의 요청으로 보내느냐"뿐이다 ([ADR-003](docs/adr/003-save-strategies-shared-path.md)).
- **낙관적 잠금**: `version` 조건 UPDATE. 이 과정에서 전체 전송(B)이 **다른 사용자가 바꾼, 손대지 않은 행**을 사용자 수정으로 오인한다는 약점을 발견했다.
- **실패 분류와 멱등성**: 실패 응답에 `TX=ROLLED_BACK|...` 상태를 싣는다. 저장 트랜잭션 안에 요청번호와 요청 내용 지문(SHA-256)을 기록해, 같은 요청은 한 번만 반영하고 다른 내용의 재사용은 거부한다 ([ADR-004](docs/adr/004-failure-classification-idempotency.md)).
- **Nexacro 통신**: 라이선스 파일이 필요한 서버 라이브러리 대신 공식 문서의 PlatformXML 형식을 직접 구현했다(XXE 차단 포함) ([ADR-001](docs/adr/001-platformxml-codec.md)).

## 구성
| 경로 | 내용 |
|---|---|
| `backend/` | Spring Boot 3.3 / Java 17 / MyBatis / MySQL 8, PlatformXML 코덱 |
| `frontend/nexacro/` | Nexacro N 화면 `frmPriceBatch.xfdl` |
| `database/` | 스키마(CHECK 제약, 결정적 시드), 프로젝트 전용 MySQL 인스턴스 스크립트 |
| `benchmark/` | 벤치마크 스크립트, 원본 CSV, 집계, 보고서 |
| `docs/` | [ADR](docs/adr/), [API](docs/API.md), [TEST_REPORT](docs/TEST_REPORT.md), [TROUBLESHOOTING](docs/TROUBLESHOOTING.md), [PORTFOLIO](docs/PORTFOLIO.md) |
| `screenshots/` | 화면 검증 캡처 |

## 실행
사전 조건: Windows, JDK 17, MySQL Server 8.0 바이너리(`C:\Program Files\MySQL\MySQL Server 8.0`), Python 3, Git Bash, Nexacro N Studio V24.

```bash
# 1) 프로젝트 전용 MySQL 인스턴스 (127.0.0.1:3307) + 스키마 + 시드 1,000건
./database/localdb.sh start
./database/localdb.sh reset 1000

# 2) 서버 (dev 프로파일: 저장 전략 선택·장애 재현·DB 초기화 기능 활성)
cd backend && ./mvnw -q -DskipTests package && java -jar target/price-batch-0.1.0.jar --spring.profiles.active=dev

# 3) 전체 검증: DB 기동 → clean build → 단위·통합 테스트 39건 → 화면 소스 정적 검사
./scripts/verify.sh
```
화면 연결 방법: [frontend/README.md](frontend/README.md). 다른 DB는 `DB_URL`, `DB_USER`, `DB_PASSWORD` 환경 변수로 지정한다.

### 실험 재현
```bash
./benchmark/run.sh                              # S1~S6 × 3전략, 워밍업 5 + 측정 30, 라운드별 순서 무작위
./benchmark/run.sh --scenarios S2 --runs 10     # 일부만
```

## 개발 방식
AI 코딩 에이전트(Claude Code)로 구현을 가속했다. 결과를 신뢰할 수 있도록 다음 장치를 두었다.
- 하나의 검증 스크립트(`scripts/verify.sh`)를 통과해야만 커밋한다.
- 모의 객체 대신 실제 MySQL에서 롤백과 부분 반영을 확인한다.
- 별도 리뷰 에이전트로 독립 코드 리뷰를 했다. 확인된 결함은 테스트를 추가해 고정했다.
- 화면 동작은 직접 Nexacro에서 실행해 확인했다.

## 한계
- 화면에서 아직 확인하지 않은 항목: 원래 값으로 되돌린 행의 RowType, 셀 편집 중 저장, 서버 검증 거부, 미저장 경고, 연속 클릭 ([TEST_REPORT](docs/TEST_REPORT.md)).
- 성능 수치는 서버 단독(루프백) 측정이다. 실제 네트워크 지연과 Nexacro 화면 기준 측정은 포함하지 않았다.
- 통신은 PlatformXML(비압축)만 비교했다. SSV/Binary/압축은 다루지 않았다.
- MySQL 8 InnoDB 기준이며 Oracle은 다루지 않았다. 큰 트랜잭션의 잠금 경합은 측정하지 않았다.
