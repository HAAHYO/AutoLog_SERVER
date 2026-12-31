# 도메인 모델

> **상태:** `accounts`, `ledger_entries`는 **구현됨**(2026-11-25, 아래 표는 실제 엔티티와 같음). 나머지는 설계 초안입니다. 이 문서와 코드가 다르면 **코드가 진실**이며, 문서를 고칩니다.

## 도메인 패키지

| 패키지 | 엔티티 / 컴포넌트 | 테이블 | 저장소 |
|--------|-------------------|--------|--------|
| `rate` | `ExchangeRate`(시세 스냅샷), `RateCollector`, `MockMarket`, SSE 발행 | `exchange_rates` (이력, 선택) | Redis (최신 시세), Kafka `fx-rate-topic` |
| `account` | `Account` (사용자 × 통화) | `accounts` | MySQL |
| `ledger` | `LedgerEntry`, (`TxGroup`) | `ledger_entries` | MySQL |
| `order` | `FxOrder`, 매칭 엔진 | `fx_orders` | MySQL + Redis ZSet + Kafka `fx-order-matched` |
| `idempotency` | `IdempotencyKey` | `idempotency_keys` | MySQL (+ Redis 캐시) |
| `user` | `User` (등급·우대율 포함 가정) | `users` | MySQL — 인증 방식 미결정 (Q8) |

`order`는 SQL 예약어이므로 엔티티는 `FxOrder`, 테이블은 `fx_orders`로 이름을 정했습니다(기획 원안과 같음).

## accounts

| 컬럼 | 타입 | 비고 |
|------|------|------|
| id | BIGINT PK | |
| user_id | BIGINT NULL | 시스템 계좌면 NULL |
| owner_key | VARCHAR(40) | `USER:<userId>` 또는 `SYSTEM`. 유니크 제약용 (NULL 문제 회피) |
| currency | ENUM (MySQL, Hibernate 기본) | `CurrencyCode` enum: KRW, USD, JPY, EUR. `EnumType.STRING` |
| balance | DECIMAL(19,4) | 원장 잔액의 **캐시**. 진실의 원천은 ledger_entries |
| version | BIGINT | `@Version` 낙관적 락 |
| type | VARCHAR(30) | USER / SYSTEM_FX_POSITION / SYSTEM_SPREAD_REVENUE / SYSTEM_EXTERNAL_CLEARING(충전·출금) |
| created_at, updated_at | DATETIME(6) | `BaseTimeEntity` (UTC `Instant`) |

- UNIQUE 제약: `(owner_key, currency, type)`. `user_id`로 걸면 시스템 계좌(NULL)의 중복을 막지 못해서(MySQL은 NULL끼리 다르다고 봄), NULL이 아닌 `owner_key`를 둡니다.
- 잔액은 엔티티 메서드 `debit(amount)`와 `credit(amount)`로만 바꿉니다. 사용자 계좌에서 `debit` 결과가 음수가 되면 `BusinessException(INSUFFICIENT_BALANCE)`(422)를 던집니다.
- **시스템 계좌는 잔액을 캐시하지 않습니다.** `balance`는 0으로 유지되고, 잔액은 원장 합계로만 계산합니다(체결마다 같은 행을 갱신하는 락 경합을 피하기 위해). 음수 포지션도 허용합니다.

## ledger_tx_groups — 거래 묶음 헤더

| 컬럼 | 타입 | 비고 |
|------|------|------|
| tx_group_id | VARCHAR(36) PK | 같은 거래의 동시 중복 기록을 기본키 위반으로 막음 |
| created_at | DATETIME(6) | UTC |

`LedgerService.post()`가 엔트리보다 먼저 INSERT합니다. 중복이면 `LEDGER_DUPLICATE_TX_GROUP`(409)입니다.

## ledger_entries — 핵심 테이블

| 컬럼 | 타입 | 비고 |
|------|------|------|
| id | BIGINT PK | |
| tx_group_id | VARCHAR(36) | 경제적 사건 하나 = 그룹 하나. 호출부가 정함(예: UUID, `order:{id}:execute`) |
| account_id | BIGINT | |
| currency | ENUM | 원안에 없던 컬럼(추가함). accounts를 조인하지 않고도 통화별 합계와 대사를 할 수 있음 |
| entry_type | VARCHAR(6) | DEBIT / CREDIT |
| amount | DECIMAL(19,4) | 항상 > 0 |
| balance_after | DECIMAL(19,4) NULL | 이 엔트리를 반영한 뒤의 계좌 잔액. 시스템 계좌는 NULL |
| applied_rate | DECIMAL(19,8) NULL | 적용환율. 환전이 아닌 거래는 NULL |
| created_at | DATETIME(6) | UTC |

- **append-only**입니다. 엔티티에 변경 메서드를 두지 않고(모든 컬럼 `updatable = false`), 리포지토리에서 delete를 호출하지 않습니다.
- 기록은 `TxGroup.builder(...).debit(...).credit(...).build()`로 묶음을 만들고 `LedgerService.post()`로 전기합니다. `build()`에서 통화별 균형을 검증하고, `post()`에서 계좌 통화 일치를 확인하며 사용자 잔액과 `balance_after`를 같은 트랜잭션에서 갱신합니다.
- `post()`는 계좌 UPDATE를 엔트리 INSERT보다 먼저 flush합니다(외래키 공유 락으로 인한 MySQL 데드락 방지, `hibernate.order_updates=true`로 id 순서). 같은 계좌를 동시에 갱신하면 늦은 쪽이 `@Version` 충돌로 실패하고, 이는 `CONCURRENT_UPDATE`(409, 재시도 가능)로 응답합니다.
- 잔액 부족 검사는 거래 묶음의 순변화가 아니라 **라인 순서대로** 합니다. 한 묶음 안에서도 잔액이 한순간이라도 음수가 되는 순서를 허용하지 않는 보수적인 설계입니다. 같은 계좌를 출금 후 입금하는 묶음이 필요하면 입금 라인을 먼저 둡니다.
- 대사: `LedgerReconciliationService.reconcileAccount()`(사용자 계좌의 원장 합계 = balance = 마지막 balance_after, 시스템 계좌는 `matched = null`로 비교 불가), `verifyCurrencyBalances()`(통화별 전체 Σ DEBIT = Σ CREDIT)
- 인덱스: `(account_id, id)`(계좌별 내역 cursor 페이지네이션), `(tx_group_id)`

### Q2: 원장의 엄격도 — **B로 결정 (2026-11-25)**

아래 두 안을 비교한 뒤 **(B)**를 택했습니다. (A)는 비교 기록으로 남겨 둡니다.

**USD 100 매수(적용환율 1,365, 기준율 1,350, 스프레드 수익 1,500원) 예시**

**(A) 기획 원안: 사용자 계좌 쌍 — 채택하지 않음**

| account | currency | type | amount |
|---------|----------|------|--------|
| 사용자 KRW | KRW | DEBIT(출금) | 136,500 |
| 사용자 USD | USD | CREDIT(입금) | 100.00 |

- 단순하고 원안과 같습니다.
- 대신 통화가 다른 두 줄이라, **같은 통화 안에서 차변 = 대변 검증이 성립하지 않습니다.** 스프레드 수익이 어디에도 기록되지 않습니다.
- 대사는 "Σ(KRW 엔트리) = KRW 잔액 합계" 수준까지만 가능합니다.

**(B) 채택: 시스템 계정을 포함한 통화별 균형**

| account | currency | type | amount |
|---------|----------|------|--------|
| 사용자 KRW | KRW | DEBIT | 136,500 |
| 시스템 FX 포지션 KRW | KRW | CREDIT | 135,000 |
| 시스템 스프레드 수익 KRW | KRW | CREDIT | 1,500 |
| 시스템 FX 포지션 USD | USD | DEBIT | 100.00 |
| 사용자 USD | USD | CREDIT | 100.00 |

- tx_group 안에서 **통화별로 Σ DEBIT = Σ CREDIT**이 성립합니다. KRW는 136,500 = 135,000 + 1,500, USD는 100 = 100입니다.
- 스프레드 수익이 원장에 남습니다.
- "모든 돈이 어디서 와서 어디로 갔는지"를 원장만 보고 재구성할 수 있습니다. 면접에서 "복식부기"를 설명하기에 가장 설득력 있는 형태입니다.
- 비용은 엔트리 수 증가(2개 → 5개)와 시스템 계정 락 경합입니다. 시스템 계정 잔액은 캐시하지 않고 원장 합계로만 관리하면 경합을 피할 수 있습니다.

> 위 표에서 "사용자 계정은 DEBIT이 출금"이라는 부호 관례는 기획 원안(원화 출금 = DEBIT)을 따랐습니다. 회계상 자산 관점과는 반대이므로, 구현할 때 관례를 하나로 확정하고 여기에 적습니다.

## fx_orders (구현됨: 시장가 매수, 지정가 매수)

| 컬럼 | 타입 | 비고 |
|------|------|------|
| id | BIGINT PK | |
| user_id | BIGINT | 인덱스 `(user_id, id)`(목록 cursor), `(status, order_type)`(인덱스 재구축) |
| account_id | BIGINT FK | 출금 계좌(매수면 KRW) |
| order_type | VARCHAR(10) | MARKET / LIMIT |
| side | VARCHAR(4) | BUY (SELL은 Q7 결정 후) |
| target_currency | ENUM | 원안에 없던 컬럼(추가함) |
| target_rate | DECIMAL(19,8) NULL | LIMIT만. MARKET은 NULL |
| krw_amount | DECIMAL(19,4) | |
| status | ENUM (MySQL, Hibernate 기본) | PENDING / COMPLETED / FAILED / CANCELLED. **상수를 추가하면 수동 ALTER** (아래) |
| failure_reason | VARCHAR(50) NULL | FAILED일 때 사유: `ErrorCode` 이름(`INSUFFICIENT_BALANCE`, `BALANCE_LIMIT_EXCEEDED`, `ORDER_AMOUNT_TOO_SMALL`) 또는 `EXECUTION_RETRY_EXHAUSTED` |
| base_rate, applied_rate | DECIMAL(19,8) NULL | 체결 시 기준율·적용환율 |
| spread_rate, preferential_rate | DECIMAL(7,6) NULL | 체결 시 스프레드율·우대율 |
| rate_source, rate_observed_at | VARCHAR(30), DATETIME(6) NULL | 체결에 쓴 시세의 출처와 관측 시각 |
| foreign_amount | DECIMAL(19,4) NULL | 받은 외화 |
| tx_group_id | VARCHAR(36) NULL UNIQUE | 체결 원장 묶음. 시장가는 UUID, 지정가는 `limit-order:{orderId}`(주문당 하나라 기본키가 이중 체결을 막음) |
| executed_at | DATETIME(6) NULL | 체결 시각 |
| closed_at | DATETIME(6) NULL | 종결(COMPLETED, FAILED, CANCELLED) 시각. PENDING이면 NULL |
| version | BIGINT | `@Version` |

- 시장가 매수는 한 트랜잭션에서 원장 전기(5줄, 스프레드 수익이 0이면 4줄) → 주문 생성·`complete()`·INSERT 순서로 합니다. 주문 INSERT를 전기 뒤에 두는 이유는, `fx_orders` → `accounts` 외래키의 공유 락이 계좌 UPDATE보다 먼저 걸리면 MySQL 데드락이 나기 때문입니다. 잔액이 부족하면 트랜잭션 전체가 롤백되어 **주문 행이 남지 않습니다**(즉시 주문이라 FAILED를 남기지 않음, 응답 422).
- 금액 계산은 `MarketBuyCalculator`: 외화 = krwAmount × rateUnit / 적용환율(내림), 포지션 KRW = 외화 × 기준율 / rateUnit(내림), 스프레드 수익 = 나머지.
- 멱등성 키는 `fx_orders`가 아니라 `idempotency_keys`에서 관리합니다.
- 지정가 매수(`feat/limit-order`): 등록할 때 KRW를 묶지 않고(Q6) PENDING으로 저장합니다. 입금받을 외화 계좌는 등록할 때 미리 엽니다(체결은 요청 밖 컨슈머에서 일어나므로). 체결 조건은 **적용환율 ≤ 목표환율**(같으면 체결, Q12)이고, 판정은 체결 시점의 최신 시세로 BigDecimal끼리 합니다(`FxOrder.isTargetReached`).
- **기존 MySQL DB에 수동 적용할 SQL** (`ddl-auto: update`는 네이티브 enum 상수 추가를 반영하지 않음. `closed_at` 컬럼과 인덱스는 자동으로 추가됨):
  ```sql
  ALTER TABLE fx_orders MODIFY status enum('PENDING','COMPLETED','FAILED','CANCELLED') NOT NULL;
  -- 이 컬럼이 생기기 전에 체결된 시장가 주문은 closed_at이 NULL이다. 종결 주문에는 closedAt이 있다는 응답 계약에 맞춘다
  UPDATE fx_orders SET closed_at = executed_at WHERE status = 'COMPLETED' AND closed_at IS NULL;
  ```
- 지정가 등록은 **목표환율에서도 받을 외화가 0이면 422(`O002`)**로 거절합니다. 체결 때 적용환율은 목표환율 이하라서, 등록을 통과한 주문은 체결 때 금액이 0이 되지 않습니다.
- 취소는 계좌 락을 잡지 않습니다. 체결과 동시에 일어나면 `fx_orders.version`이 늦게 커밋하는 쪽을 실패시킵니다(취소가 늦으면 409 `C004`, 체결이 늦으면 원장 전기까지 롤백).

### 상태 머신

```
MARKET: 생성과 같은 트랜잭션에서 COMPLETED (실패하면 롤백되어 행이 남지 않음)

LIMIT:  PENDING ──(목표환율 도달, 체결 성공)──▶ COMPLETED
           ├────(잔액 부족 등, 재시도 소진)───▶ FAILED
           ├────(사용자 취소, Q5)─────────────▶ CANCELLED
           └────(만료)────────────────────────▶ EXPIRED     ← 나중에 (Q5)
```

- 종결 상태에서는 전이를 허용하지 않습니다(409).
- 전이는 엔티티 메서드로만 합니다: `complete(execution, now)`, `fail(reason, now)`, `cancel(now)`. 셋 다 `closed_at`을 함께 기록합니다.
- **분할 매수(Q3)**: 이번에는 분할 없음(주문 1건 = 체결 1회). 분할을 도입하면 `fx_orders` 1건 아래에 `fx_order_tranches`(회차별 목표환율, 금액, 상태) 테이블을 두고, **ZSet 멤버와 체결의 단위를 회차(tranche)로** 하는 구조를 권장합니다. 주문의 상태는 회차 상태들을 모아 결정합니다(PARTIALLY_COMPLETED 추가 검토).

## idempotency_keys (구현됨)

| 컬럼 | 타입 | 비고 |
|------|------|------|
| id | BIGINT PK | |
| user_id, idem_key | BIGINT, VARCHAR(64) | UNIQUE `(user_id, idem_key)`. 키는 **사용자 범위**에서 유일 (Q10 보수적 가정) |
| request_hash | VARCHAR(64) | 요청 본문 JSON의 SHA-256. 같은 키에 다른 본문이면 422 (`I003`) |
| response_body | LOB NULL | 처음 응답 JSON. 같은 키·같은 본문이면 그대로 재전송 |
| created_at | DATETIME(6) | TTL 정리 기준 (정리 작업과 보관 기간은 Q10 미결정) |

- 레코드는 **비즈니스 처리와 같은 트랜잭션** 맨 앞에서 INSERT합니다. 같은 키가 동시에 오면 늦은 쪽은 먼저 온 트랜잭션이 끝날 때까지 기다렸다가 유니크 위반으로 실패하고 409(`I002`)를 받습니다. 재시도하면 처음 응답을 받습니다.
- 처리가 실패해 롤백되면 레코드도 사라집니다. 그래서 실패한 요청(예: 잔액 부족)은 같은 키로 다시 시도할 수 있습니다. **실패 응답은 저장하지 않습니다.**
- 키 형식은 `[A-Za-z0-9_-]{1,64}`입니다. 헤더가 없거나 형식이 틀리면 400(`I001`)입니다.

## Redis 키 설계

| 키 | 타입 | 내용 |
|----|------|------|
| `fx:rate:{CUR}` | Hash (구현됨) | `baseRate`(문자열), `observedAtMicros`(에포크 마이크로초), `source`. 저장된 관측 시각보다 과거이거나 같은 틱은 Lua 스크립트로 원자적으로 버림 (`LatestRateCache`) |
| `fx:orders:buy:{CUR}` | ZSet (구현됨) | member = `{orderId}:{출금 계좌 id}`, score = target_rate. **매수 조건: 적용환율 ≤ target** → `ZRANGEBYSCORE key {적용환율} +inf` + `ZREM`을 Lua 하나로 (`RedisLimitOrderIndex`) |
| `fx:orders:sell:{CUR}` | ZSet | **매도 조건: 현재환율 ≥ target** → `ZRANGEBYSCORE key -inf {현재환율}` (Q7) |
| `lock:account:{accountId}` | Redisson lock (구현됨) | 출금 계좌 단위 분산 락. wait 3초, lease 10초 고정(watchdog 안 씀). 잔액을 줄이는 작업(시장가 매수, 지정가 체결·실패)만 잡음. 충전·취소는 `@Version`에 맡김 |
| `idem:{key}` | String (TTL) | 멱등성 빠른 경로 (DB가 최종 판정) |

> ZSet의 score는 double입니다. 목표환율을 score로 쓰면 비교 정밀도가 double로 떨어지므로, **ZSet은 후보를 거르는 용도로만 쓰고, 체결 직전에 DB의 `BigDecimal` target_rate로 다시 비교**합니다. `BigDecimal → double` 변환은 크기 순서를 뒤집지 않으므로(단조) 목표환율 ≥ 적용환율인 주문은 빠짐없이 후보로 나오고, 같은 double로 반올림된 경계 주문만 잘못 섞일 수 있습니다(체결 판정에서 걸러 인덱스에 되돌림). 자세한 내용은 `kafka-redis-pipeline` 스킬을 참고하세요.

## 체결 흐름 (구현됨)

```
1. 시세 틱 (fx-rate-topic) 수신 → Redis 최신 시세 저장 (더 과거·같은 시각 틱은 버림)
2. SSE 전송(전용 스레드로 넘김) 뒤, 저장에 성공한 틱만 LatestRateUpdated 이벤트 → LimitOrderMatcher (인스턴스가 여럿이면 저장에 성공한 한 곳만 매칭)
3. 그 기준율의 매수 적용환율로 Lua(ZRANGEBYSCORE + ZREM) → 꺼낸 주문만 진행 (한 번에 100개, 빈 결과가 나오거나 틱당 10번이 될 때까지)
4. fx-order-matched 발행 (key = 출금 계좌 id → 같은 계좌의 체결은 같은 파티션에서 순서대로)
5. 체결 컨슈머 (그룹 autolog-execution, LimitOrderExecutionFacade):
     a. 분산 락 획득 (lock:account:{출금 계좌 id}, wait 3초 / lease 10초)
     b. 트랜잭션 (LimitOrderExecutionService, 다른 빈)
        - 주문 조회: PENDING이 아니면 SKIPPED (멱등 컨슈머)
        - 체결 시점 최신 시세(10초 신선도)로 적용환율 계산 → 목표환율과 BigDecimal 비교
            · 시세 없음(R002)          → PENDING 그대로, 커밋 뒤 ZSet에 되돌림 (DEFERRED)
            · 적용환율 > 목표환율      → PENDING 그대로, 커밋 뒤 ZSet에 되돌림 (NOT_REACHED)
        - 원장 전기 (tx_group = limit-order:{orderId}, 5줄, 균형 검증) + 잔액 갱신(@Version)
        - 주문 COMPLETED
     c. 커밋
     d. 락 해제   ← 커밋 "후"
6. 실패 분류
     - 잔액 부족·잔액 한도·금액 너무 작음: 재시도 없이 같은 락 안 새 트랜잭션에서 FAILED(사유 = ErrorCode 이름)
     - 그 밖의 예외: 2초 × 5회 재시도 → 재시도를 다 쓰면 원인으로 나눈다 (OrderMatchedRecoverer, PRODUCT Q13)
         · 인프라 원인(락 대기 초과 A006, 락 저장소 장애 A007, @Version·DB 락 충돌, DB 접속·일시 오류):
           DLT로 보내지 않는다. 주문은 PENDING 그대로, 재구축(7)이 인덱스에 다시 넣어 다음 매칭을 기다린다
         · 그 밖(입금 계좌 없음 같은 버그): fx-order-matched.DLT (같은 파티션 번호)
     - DLT 컨슈머: PENDING이면 FAILED(EXECUTION_RETRY_EXHAUSTED), 이미 종결이면 그대로
     - 읽을 수 없는 메시지: 재시도 없이 DLT → DLT에서도 못 읽으면 ERROR 로그만
7. 인덱스 정합성 (LimitOrderIndexResync, 앱 시작 때와 5분마다): ZSet 멤버를 먼저 읽고 → DB의 PENDING 지정가 주문을 읽어 →
   빠진 주문은 통화별로 한 번에 ZADD, DB에 PENDING이 없는 멤버(종결 주문, 형식이 틀린 멤버)는 한 번에 ZREM.
   Redis 재시작, 커밋 뒤 ZADD·ZREM 실패, 꺼낸 뒤 발행 실패·프로세스 종료를 메운다. 다시 매칭돼도 5-b의 PENDING 검사로 한 번만 체결된다.
   (인덱스를 먼저 읽어야, 그 사이 새로 등록된 주문을 "DB에 없다"고 지우지 않는다.)
```

- 알림(PRODUCT ④ "FAILED + 알림")은 채널이 정해지지 않아 아직 없습니다. 실패는 WARN 로그와 주문 조회 API의 `failureReason`으로 확인합니다.
- 시장가 매수도 같은 계좌 락을 잡습니다(즉시 환전과 지정가 체결이 동시에 실행되어 잔액이 음수가 되는 것을 막음). 충전과 취소는 잔액을 줄이지 않아 락 없이 `@Version`에 맡깁니다.
