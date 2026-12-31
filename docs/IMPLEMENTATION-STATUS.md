# 구현 현황 — 스펙 vs 코드

> 기능을 추가하거나 바꿀 때마다 이 문서를 함께 갱신합니다. 마지막 갱신: 2026-12-31 (지정가 주문)

## 현재 있는 것

| 항목 | 위치 | 비고 |
|------|------|------|
| Spring Boot 4.2.0 / Java 17 프로젝트 | `build.gradle` | Web MVC, JPA, Validation, Actuator, Lombok — 4.2 유지로 결정 (Q1) |
| 프로필 설정 | `application.yml`, `application-local.yml`, `src/test/resources/application-test.yml` | local은 MySQL(`ddl-auto: update`), test는 H2. `no-infra`는 Redis·Kafka 없이 고정 시세로 실행 (`local,no-infra`). test와 no-infra는 JVM 안 계좌 락(`fx.lock.provider=local`)을 쓰고 지정가 매칭을 끈다(`fx.matching.enabled=false`: 등록·조회·취소만, 체결 없음) |
| JPA Auditing + `BaseTimeEntity` | `global/config`, `global/entity` | `createdAt`, `updatedAt` (`Instant`, UTC) |
| 공통 예외 처리 | `global/exception` | `ErrorCode`, `BusinessException`, `ErrorResponse`, `GlobalExceptionHandler` |
| 헬스 체크 | `GET /actuator/health` | |
| 테스트 | 157개: 단위(적용환율, 반올림, 계좌, TxGroup, 매수 계산, Mock Market, 시세 수신·SSE, Redis 시세 신선도, 주문 전이, 매칭, 인덱스 재구축, 로컬 락), `@DataJpaTest`(원장, 계좌 유니크, QueryDSL), API 통합(`ExchangeApiTest`, `LimitOrderApiTest`, H2), 체결 통합(`LimitOrderExecutionTest`, H2), MySQL 통합(`ExchangeMySqlIntegrationTest`), Redis·Kafka 통합(`RateStreamingIntegrationTest`, `LimitOrderRedisIntegrationTest`, `LimitOrderPipelineIntegrationTest`) | Testcontainers 테스트는 Docker가 없으면 건너뜀 (로컬 skip, CI 실행) |
| 원장 핵심 | `global/money`, `domain/account`, `domain/ledger`, `domain/rate/service/AppliedRateCalculator` | HTTP 엔드포인트 없음 (서비스 계층까지) |
| CI | `.github/workflows/ci.yml` | develop·main 대상 PR과 푸시 시 `./gradlew build`. Docker가 있어서 MySQL 통합 테스트(`ExchangeMySqlIntegrationTest`)도 여기서 돈다 |
| 로컬 인프라 | `docker-compose.yml` | MySQL 8(호스트 포트 3307), Redis 7.4, Kafka 4.1 KRaft |
| 인프라 의존성 | `build.gradle` | Spring Data Redis, Spring Kafka, Redisson 코어 4.8.0, QueryDSL 7.8(OpenFeign), Testcontainers 2.x(+ `testcontainers-redis`) — Redis·Kafka는 시세 스트리밍과 지정가 매칭·체결, Redisson은 계좌 락에서 사용. QueryDSL은 아직 안 씀 |
| 하네스 | `AGENTS.md`, `CLAUDE.md`, `.claude/` | |
| 도메인 패키지 | `domain/{rate,account,ledger,order,idempotency}` | 기능별 패키지 구조 |
| 사용자 식별 (임시) | `global/web/CurrentUserId` | 인증(Q8) 전까지 `X-User-Id` 헤더 |
| 금액 JSON 직렬화 | `global/config/JacksonConfig` | `BigDecimal` → plain string (#13) |
| 시세 스트리밍 | `domain/rate/{messaging,cache,scheduler}`, `global/config/{KafkaTopics,RedisKeys,KafkaTopicConfig,SchedulingConfig}` | Mock Market → `fx-rate-topic`(키 = 통화) → 인스턴스별 컨슈머 그룹 → Redis `fx:rate:{CUR}` + SSE. 단일 인스턴스 전제(`@Scheduled`) |
| 지정가 주문 | `domain/order/{cache,messaging,scheduler,facade,service}`, `global/config/{KafkaConsumerConfig,RedissonConfig}` | 등록 → (커밋 뒤) ZSet `fx:orders:buy:{CUR}` → 최신 시세 갱신마다 매칭 → `fx-order-matched`(키 = 출금 계좌) → 체결 컨슈머(계좌 락 + `@Version`) → COMPLETED / FAILED. 재시도 후 `fx-order-matched.DLT`. 흐름은 `docs/DOMAIN-MODEL.md` "체결 흐름" |
| 계좌 락 | `global/lock`, `global/config/RedissonConfig` | 출금 계좌 단위. Redisson(`lock:account:{id}`, wait 3초·lease 10초, 재시도 0회) 또는 JVM 안 락. 잔액을 줄이는 시장가 매수와 지정가 체결·실패만 잡는다. 충전·취소는 `@Version`으로 충분해서 Redis 장애가 번지지 않게 잡지 않는다 |

## API

시세 스트림을 뺀 모든 API는 `X-User-Id` 헤더가 필요합니다(인증 전 임시). 금액과 환율은 JSON 문자열입니다.

| Method | Path | 설명 | 헤더 | 성공 |
|--------|------|------|------|------|
| GET | `/api/v1/accounts` | 내 계좌 목록과 잔액 | X-User-Id | 200 |
| POST | `/api/v1/accounts/deposits` | 모의 충전 (KRW) `{"amount":"50000"}` | X-User-Id, Idempotency-Key | 201 |
| POST | `/api/v1/orders/market` | 시장가 매수 `{"targetCurrency":"USD","krwAmount":"136500"}` | X-User-Id, Idempotency-Key | 201 |
| POST | `/api/v1/orders/limit` | 지정가 매수 등록 `{"targetCurrency":"USD","krwAmount":"1000000","targetRate":"1350"}`. 적용환율 ≤ 목표환율이면 자동 체결. KRW는 묶지 않음 | X-User-Id, Idempotency-Key | 201 |
| GET | `/api/v1/orders?cursor=&size=` | 내 주문 목록 (최신순, `size` 기본 20·최대 100, 응답 `nextCursor`가 null이면 마지막 페이지) | X-User-Id | 200 |
| GET | `/api/v1/orders/{orderId}` | 주문 조회 (시장가·지정가) | X-User-Id | 200 |
| POST | `/api/v1/orders/{orderId}/cancel` | 지정가 주문 취소 | X-User-Id | 200 |
| GET | `/api/v1/rates/stream` | 실시간 시세 SSE. 연결 직후 `:connected` 주석과 통화별 현재 시세, 이후 틱마다 `event: rate` + `{"currency","baseRate","observedAt","source"}`, 15초마다 heartbeat 주석 | — | 200 (`text/event-stream`) |

주요 실패: 400(`C001` 입력, `U001` X-User-Id, `I001` Idempotency-Key, `O001` 통화), 404(`O004` 주문 없음, 다른 사용자의 주문 포함), 409(`I002` 같은 키 처리 중, `C004` 동시 수정, `A006` 같은 계좌 거래 처리 중, `O003` 이미 종결된 주문 취소), 415(`C005` JSON이 아닌 Content-Type), 422(`A002` 잔액 부족, `A005` 잔액 한도 초과, `I003` 키 재사용, `O002` 금액 너무 작음, 지정가는 목표환율 기준으로 등록할 때 검사), 503(`R002` 시세 없음, 10초 넘게 지난 시세, Redis 접속 불가, `A007` 락 저장소 접속 불가). Accept가 맞지 않으면 본문 없이 406

## 기능 현황 (PRODUCT.md의 MVP 4단계)

| 단계 | 기능 | 상태 | 막는 것 |
|------|------|------|---------|
| 0 | 인프라: Docker Compose (MySQL, Redis, Kafka) | **구현** (`docker-compose.yml`) | — |
| 0 | 의존성: QueryDSL, Redisson, Spring Kafka, Testcontainers | **구현** (`build.gradle`) | — |
| ① | `CurrencyCode` (KRW, USD, JPY, EUR) | **구현** (`global/money`, JPY 100엔당) | — |
| ① | Mock Market 제너레이터 | **구현** (`MockMarket`, 시드 고정 가능, 시작 시세 ±5%) | — |
| ① | 외부 환율 API Collector | 미구현 | API 선정 |
| ① | `fx-rate-topic` 발행/구독 → Redis 최신 시세 | **구현** (과거 틱은 Lua로 원자적으로 버림) | — |
| ① | SSE 시세 스트림 | **구현** (`GET /api/v1/rates/stream`) | — |
| ② | `accounts` (다통화 지갑, `@Version`) | **구현** (조회 API, 첫 사용 시 자동 개설, 시스템 계좌 시드) | — |
| ② | `ledger_entries` (tx_group, 통화별 균형 검증, balance_after) + 시스템 계정 | **구현** (`TxGroup`, `LedgerService.post`, 헤더 `ledger_tx_groups`) | 시스템 계좌 시드는 `feat/exchange` |
| ② | 적용환율 계산 (스프레드, 우대율) | **구현** (`AppliedRateCalculator`, `FxRoundingPolicy`) | — |
| ② | 충전 (모의) | **구현** (`POST /api/v1/accounts/deposits`, KRW만) | — |
| ② | 즉시 환전 (MARKET) | **구현** (`POST /api/v1/orders/market`, 매수만. 시세는 Redis 최신 시세, 10초 신선도 검사 — Q11) | 매도는 Q7 |
| ③ | 지정가 주문 등록 / 조회 / 취소 (`fx_orders`) | **구현** (매수만, 분할 없음 Q3, 취소만 Q5, hold 없음 Q6) | 분할(Q3), 만료(Q5), 매도(Q7) |
| ③ | ZSet 매칭 엔진 → `fx-order-matched` | **구현** (`LimitOrderMatcher`, Lua로 원자적 후보 추출, DB 기준 주기 재구축) | — |
| ③ | 체결 컨슈머 | **구현** (`OrderMatchedListener` → `LimitOrderExecutionFacade`, 적용환율 기준 재판정 Q12) | — |
| ④ | `idempotency_keys` + `Idempotency-Key` 처리 | **구현** (사용자 범위 키, 실패 응답은 저장 안 함) | 보관 기간·정리(Q10) |
| ④ | Redisson 계좌 락 + `@Version` | **구현** (`global/lock`, 시장가 매수·지정가 체결에 적용) | — |
| ④ | DLQ, 재시도, FAILED 처리, 알림 | **구현** (알림 제외. 2초 × 5회 → DLT → FAILED) | 알림 채널 미정 |
| ④ | 대사(Reconciliation) 쿼리 / API | 쿼리·서비스 **구현** (`LedgerReconciliationService`), API 미구현 | — |
| — | k6 부하·동시성 테스트 | 미구현 | 위 기능 |
| — | 회원, 인증 | 미구현 | Q8 |

## 추천 구현 순서

Kafka와 Redis 없이도 검증할 수 있는 **원장 핵심**부터 쌓고, 비동기 계층은 그 위에 올립니다. 비동기 계층에서 버그가 났을 때 원장 쪽이 이미 검증되어 있으면 원인을 좁히기 쉽기 때문입니다.

```
0. ~~BaseTimeEntity → Instant (이슈 #1)~~ 완료  ※ Q1(Boot 4.2 유지), Q2(원장 모델 B)는 결정됨
1. CurrencyCode + AppliedRateCalculator (순수 로직 + 단위 테스트)
2. accounts + ledger_entries + 균형·balance_after 검증 + 대사 쿼리
3. 모의 충전 + 즉시 환전(MARKET) API — DB 락(@Version)만으로 먼저 완성
4. idempotency_keys + Idempotency-Key
5. Docker Compose (MySQL, Redis, Kafka) + 의존성 추가
6. Mock Market → fx-rate-topic → Redis 최신 시세 → SSE
7. 지정가 주문 등록 + ZSet 등록 (AFTER_COMMIT)
8. 매칭 엔진 → fx-order-matched → 체결 컨슈머 (Redisson 락 + @Version)
9. DLQ, 재시도, FAILED, 알림
10. 동시성 테스트(Testcontainers) + k6
11. (선택) 외부 환율 API Collector, Prometheus/Grafana, 인증
```

## 브랜치 계획

브랜치와 PR은 아래 묶음 단위로 만듭니다. 묶음 안의 작은 작업은 커밋으로 나눕니다. "추천 순서 번호"는 바로 위 "추천 구현 순서"의 0~11 번호입니다. "기능 현황" 표의 단계(0, ①~④)와는 다른 번호입니다.

| 브랜치 | 추천 순서 번호 | 이슈 | 내용 |
|--------|-----------|------|------|
| `feat/ledger-core` | 0~2 | #5 | `BaseTimeEntity` → `Instant`, `CurrencyCode`, 적용환율 계산기, `accounts`, `ledger_entries`(모델 B, 시스템 계정), 균형·balance_after 검증, 대사 |
| `feat/exchange` | 3~4 | #6 | 모의 충전, 즉시 환전(MARKET) API, `idempotency_keys` + `Idempotency-Key` |
| `chore/infra` | 5 | #7 | Docker Compose(MySQL, Redis, Kafka), QueryDSL·Redisson·Spring Kafka·Testcontainers 의존성 |
| `feat/rate-streaming` | 6 | #8 | Mock Market, `fx-rate-topic`, Redis 최신 시세, SSE. Redis를 쓰기 시작하면 `application.yml`의 `management.health.redis.enabled: false`를 지운다 |
| `feat/limit-order-placement` | 7 | #9 | 지정가 주문 등록·조회·취소, ZSet 인덱스(AFTER_COMMIT), 계좌 분산 락 (파일 수가 많아 `feat/limit-order`에서 나눔, 2026-12-31) |
| `feat/limit-order` | 8~9 | #9 | ZSet 매칭, `fx-order-matched` 체결 컨슈머, DLQ·FAILED |
| `test/load` | 10 | #10 | 동시성 통합 테스트, k6 |
| `feat/external-collector` | 11 | — | 외부 환율 API Collector (한국수출입은행 등) |
| `chore/monitoring` | 11 | — | Prometheus/Grafana |
| `feat/auth` | 11 | — | `user` 도메인, 회원·인증, Spring Security (Q8 결정 후) |
| `chore/harness` | — | — | 하네스, 규칙 문서, 프로젝트 구조처럼 기능과 무관한 정비 |

진행하면서 묶음이 너무 커지면(예: PR 하나에 파일 40개 이상), 사용자와 상의해 둘로 나눕니다. 어느 묶음에도 맞지 않는 요청이 오면 이 표에 묶음을 추가할지 사용자에게 물어봅니다.

## 알려진 이슈 / 결정 대기

| # | 내용 | 영향 | 제안 |
|---|------|------|------|
| 1 (#11) | ~~`BaseTimeEntity`가 `LocalDateTime`을 사용~~ → **`Instant`로 변경 (2026-11-25)** | 감사 시각 | **MySQL 8.0.44에서 확인 (2026-12-01)**: `DATETIME(6)`으로 생성되고 UTC로 저장됨 |
| 2 | ~~Spring Boot 4.2.0 vs 기획의 3.x~~ → **4.2 유지로 결정 (2026-11-25)** | 의존성마다 Boot 4 호환 버전을 골라야 함 | 의존성을 추가할 때 문서로 호환성 확인 |
| 3 (#12) | 마이그레이션 도구 없음 (`ddl-auto: update`) | 이름·타입 변경이 조용히 반영되지 않음 | 원장 스키마가 확정되면 Flyway 도입을 검토 |
| 4 | 테스트가 `contextLoads()` 하나뿐 | 동작 검증 수단이 없음 | 1단계부터 순수 단위 테스트 작성 |
| 5 | H2로 테스트 | MySQL 락, DECIMAL, `DATETIME(6)` 미검증 | 5단계에서 Testcontainers(MySQL, Redis, Kafka) 도입 |
| 6 (#13) | ~~금액 JSON 직렬화 방식 미결정~~ → **문자열로 결정 (2026-11-25)** | — | 전역 Jackson 설정은 `feat/exchange`에서 구현 |
| 7 | Spring Security 없음 | 모든 엔드포인트가 공개 상태 | 인증 방식이 결정되면 도입 (Q8). 그 전에는 userId를 요청 파라미터나 헤더로 대신 받음 |
| 8 | ~~시스템 계좌의 중복을 DB가 막지 못함~~ → **`owner_key` 유니크 제약으로 해결 (2026-11-25)** | — | — |
| 9 (#10) | 테스트 JVM이 C1 JIT만 씀 (`build.gradle`의 `-XX:TieredStopAtLevel=1`, 2026-12-01) | 지금은 테스트가 짧아 34~38초 → 13~14초로 빨라졌지만, 오래 도는 테스트는 C2 최적화가 없어 더 느려지고 타이밍이 운영 JVM과 달라짐 | 동시성 통합 테스트를 추가할 때 시간을 다시 재고, 느려지면 해당 태스크만 옵션을 빼거나 옵트인 프로퍼티로 바꿈 |
| 10 | 시세 컨슈머 그룹이 인스턴스 기동마다 무작위(`autolog-rate-<UUID>`) | 모든 인스턴스가 모든 틱을 받기 위한 선택이지만, 재시작마다 고아 그룹이 브로커에 남음(오프셋 보관 기간 7일 뒤 정리). 그룹 목록·lag 모니터링이 지저분해짐 | 모니터링(`chore/monitoring`)이나 다중 인스턴스 배포 때 그룹 없이 파티션을 직접 할당하는 방식(`@TopicPartition`, 오프셋 커밋 안 함)이나 인스턴스 id 고정 그룹으로 바꿈 |
| 11 | SSE 전송이 전용 스레드 하나에서 순차로 돎 | 느린 클라이언트 하나가 다른 구독자의 시세 전송을 늦출 수 있음(Kafka 컨슈머와 체결 시세 갱신은 막지 않음) | `test/load`에서 k6로 동시 접속을 재 보고, 필요하면 구독자별 대기열로 바꿈 |
| 12 | `GlobalExceptionHandler`가 `HandlerMethodValidationException`(메서드 파라미터 제약), `MissingPathVariableException`을 따로 처리하지 않음. 파라미터 오류 응답(C001)에 파라미터 이름도 없음 | 주문 조회 API(`feat/limit-order`)는 파라미터 제약 애노테이션을 쓰지 않고 서비스 가드로 검사해서 영향 없음(타입 불일치는 400). 파라미터 제약을 처음 쓸 때 500이 됨 | 파라미터 제약을 처음 쓰는 API에서 핸들러와 `errors` 필드를 함께 추가 (PR #22 셀프 리뷰) |
| 13 | 지정가 매칭에서 꺼낸 뒤 `fx-order-matched` 발행이 실패하면 그 주문은 인덱스 재구축(5분) 전까지 매칭되지 않음 | 시세가 목표에 닿아도 최대 5분 늦게 체결될 수 있음(이중 체결은 없음) | 필요해지면 Transactional Outbox나 발행 실패 시 ZADD 되돌리기 |
| 14 | 지정가 매칭·인덱스 재구축은 단일 스케줄러·인스턴스 전제(재구축 `@Scheduled`). 여러 인스턴스면 재구축이 중복으로 돎 | ZADD가 멱등이라 정합성은 같고 부하만 늘어남 | 다중 인스턴스 배포 때 ShedLock 등 검토 |
| 15 | FAILED 알림 채널 없음 (PRODUCT ④) | 사용자는 주문 조회로만 실패를 앎 | SSE 사용자 채널이나 이메일 등은 인증(Q8) 뒤에 결정 |
| 16 | 재시도(2초 × 5회)를 다 쓰면 원인과 관계없이 FAILED (PRODUCT ④ "최종 실패 시 FAILED" 원안대로) | Redis 락 저장소나 DB가 10초 넘게 내려가면, 그 사이 매칭된 주문은 고객 잔액과 무관하게 FAILED(`EXECUTION_RETRY_EXHAUSTED`)가 됨. 시세 없음(R002)만 PENDING으로 되돌림 | 인프라 원인(A006·A007·C004)은 PENDING으로 되돌리고 재구축에 맡길지 결정 필요 (PR #24 셀프 리뷰) |
