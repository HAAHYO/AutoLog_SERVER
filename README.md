## 기술 스택
- Java 17
- Spring Boot 4.2 (Web MVC, Data JPA, Validation, Actuator)
- MySQL 8, Redis 7.4, Kafka 4.1
- Gradle

## 로컬 실행
1. 인프라 실행
   - Redis와 Kafka: `docker compose up -d redis kafka` (시세 스트리밍과 체결 시세에 필요)
   - MySQL: 로컬 MySQL을 쓰거나 `docker compose up -d mysql` (호스트 포트 3307이므로 `DB_PORT=3307`). DB `autolog`는 없으면 자동 생성됩니다.
   - Docker가 없으면 `SPRING_PROFILES_ACTIVE=local,no-infra`로 실행합니다. 고정 시세로 체결하고, 시세 스트림(SSE)은 연결만 되고 시세가 오지 않습니다.
2. 환경변수 설정 (기본값: `localhost:3306`, `root`, 비밀번호 없음)

   | 변수 | 기본값 |
   | --- | --- |
   | `DB_HOST` | `localhost` |
   | `DB_PORT` | `3306` |
   | `DB_NAME` | `autolog` |
   | `DB_USERNAME` | `root` |
   | `DB_PASSWORD` | (빈 값) |
   | `SERVER_PORT` | `8080` |
   | `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` |
   | `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` |

3. 실행
   ```bash
   ./gradlew bootRun
   ```
4. 헬스 체크: `GET http://localhost:8080/actuator/health`
5. 시세 스트림: `curl -N http://localhost:8080/api/v1/rates/stream`

## 테스트
```bash
./gradlew test
```
테스트는 `test` 프로필로 H2 인메모리 DB(MySQL 모드)와 고정 시세를 사용하므로 MySQL·Redis·Kafka 없이 실행됩니다. 실제 MySQL·Redis·Kafka를 쓰는 Testcontainers 테스트는 Docker가 없으면 건너뜁니다.

## 패키지 구조
```
com.autolog.server
└── global
    ├── config      # 공통 설정 (JPA Auditing 등)
    ├── entity      # BaseTimeEntity (createdAt / updatedAt)
    └── exception   # ErrorCode, BusinessException, GlobalExceptionHandler
```
도메인 기능은 `com.autolog.server.domain.<도메인명>` 아래에 추가하는 것을 권장합니다.
