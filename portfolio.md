# 포트폴리오 정리 — Gemini 챗봇 연동 & 더미 기차 데이터 초기화

> 이 문서는 프로젝트 중 **본인이 담당한 두 파트**(① Gemini API 연동 기차 예매 챗봇, ② `DummyDataInitializer` 더미 데이터 생성기)를
> 면접 대비 + 복습용으로 정리한 것입니다. "무엇을 만들었는지"뿐 아니라 "왜 그렇게 만들었는지 / 어떤 버그가 있었고 왜 생겼는지 / 면접관이 물어볼 만한 질문"까지 포함합니다.

---

## 1. 내가 담당한 파트 한눈에 보기

| 영역 | 파일 | 역할 |
|---|---|---|
| 챗봇 API 진입점 | `chatbot/ChatbotController.java` | `/api/chatbot/chat`, `/history`, `/clear` 3개 REST 엔드포인트 |
| Gemini 연동 핵심 로직 | `chatbot/GeminiService.java` | Gemini `generateContent` API 호출, function calling 오케스트레이션, 대화 이력 DB 저장/로드 |
| 챗봇이 실행할 수 있는 "도구" 정의 | `chatbot/mcp/MCPTool.java` | Gemini에게 알려줄 함수 스펙(JSON Schema)을 정의 |
| 도구 실제 실행기 | `chatbot/mcp/MCPService.java` | Gemini가 호출한 함수명을 받아 실제 `TrainService`/`BookingService`를 호출 |
| 대화 저장 엔티티 | `chatbot/ChatMessage.java`, `ChatMessageRepository.java` | 유저별 대화 내역을 DB에 영속화 |
| 더미 데이터 생성 | `DummyDataInitializer.java` | 앱 기동 시 테스트용 KTX 기차 시간표 + 초기 사용자 자동 생성 |

**한 줄 요약**: "사용자가 자연어로 '10월 11일 서울에서 부산 가는 기차 예매해줘'라고 말하면, Gemini가 이를 이해해서 `search_trains` 함수를 스스로 호출하도록 만들고, 그 결과를 다시 Gemini에게 돌려줘서 사람이 읽을 수 있는 자연어 응답으로 바꿔주는" 대화형 예매 시스템을 만들었다.

---

## 2. 전체 아키텍처 흐름

```
[React 프론트엔드]                [Spring Boot 백엔드]                      [Gemini API]
TrainBooking_Chat.js                                                    generativelanguage
      |                                                                  .googleapis.com
      |  POST /api/chatbot/chat                                              |
      |  { message: "부산 가는 기차 알려줘" }                                    |
      v                                                                      |
ChatbotController.chat()                                                     |
      |  JWT에서 userId 추출 (다른 사람 사칭 불가)                                 |
      v                                                                      |
GeminiService.chat(message, userId)                                          |
      |  1) DB에서 최근 대화 이력 로드                                             |
      |  2) 이번 유저 메시지를 이력에 추가 + DB 저장                                  |
      v                                                                      |
callGeminiWithTools(history) ------------------------------------------------>|
      |  requestBody = { contents, tools: [search_trains, book_train, ...],  |
      |                   systemInstruction: "너는 기차 예매 도우미다..." }        |
      |<------------------------------------------------------------ candidates
      v
processGeminiResponse()
      |  응답이 텍스트면 -> 그대로 사용자에게 반환
      |  응답이 functionCall이면 (예: search_trains(origin, destination, date))
      v
handleFunctionCall()
      |  MCPService.executeTool("search_trains", {origin, destination, date})
      |     -> TrainService.searchTrains() -> TrainRepository (JPA)
      |  결과를 "functionResponse"로 history에 추가 + DB 저장
      |  다시 Gemini 호출 (재귀) -> 이번엔 텍스트 응답이 나올 때까지 반복
      v
최종 자연어 응답을 ChatbotController가 { success: true, message } 로 반환
```

핵심은 **Gemini의 "Function Calling(도구 호출)" 기능**을 쓴 것이다. Gemini에게 그냥 "기차 검색해줘"라고 텍스트만 주는 게 아니라, `tools` 필드로 "너는 이런 함수들을 호출할 수 있어"라고 알려주면, Gemini가 스스로 판단해서 `{"functionCall": {"name": "search_trains", "args": {...}}}` 형태의 응답을 준다. 서버는 이걸 실행하고 결과를 다시 Gemini에게 넣어줘서, 최종적으로 사람이 읽을 자연어 답변을 받는 **멀티턴(다단계) 왕복 구조**다.

---

## 3. `DummyDataInitializer` — 더미 데이터 생성기

- `CommandLineRunner`를 구현해서 **Spring Boot 앱이 뜰 때 자동 실행**되는 컴포넌트다.
- 2025-01-01부터 "오늘+90일"까지, 매일 용산↔광주송정 / 서울↔광주송정 / 서울↔부산 노선의 KTX를 하루 8~10편씩 생성해서 DB에 넣는다.
- 최초 실행 시 테스트 계정(`user1` / `password123`)도 함께 생성한다.

### 이번에 고친 핵심 버그
원래 코드는 **앱을 재시작할 때마다 무조건** `bookingRepository.deleteAll()` → `trainRepository.deleteAll()` → 재생성을 실행했다. 즉 배포 서버가 재시작될 때마다(배포, 장애 복구, 스케일링 등) **실제 사용자가 만든 예매 내역까지 전부 삭제**되는 구조였다. 데모 단계에서는 눈에 안 띄지만, "왜 예매한 게 사라지죠?"라는 문의가 들어올 수 있는 심각한 버그다.

**고친 방식**: 재시작 시 `TrainRepository.findTopByOrderByDepartureTimeDesc()`로 가장 마지막 기차의 출발일을 확인해서, 이미 "오늘+90일"까지 데이터가 채워져 있으면 삭제/재생성을 **완전히 스킵**하도록 가드를 추가했다. 최초 1회(또는 90일 넘게 재시작이 없었을 때)만 재생성이 일어난다.

```java
Optional<Train> latestTrain = trainRepository.findTopByOrderByDepartureTimeDesc();
boolean needsRegeneration = latestTrain.isEmpty()
        || latestTrain.get().getDepartureTime().toLocalDate().isBefore(requiredEndDate);
if (!needsRegeneration) {
    return; // 이미 최신 데이터가 있으므로 아무것도 하지 않음
}
```

### 추가로 적용한 최적화
`spring.jpa.properties.hibernate.jdbc.batch_size=50` 등을 `application.properties`에 추가해서 `trainRepository.saveAll(trains)`(약 700여 건)이 JDBC 배치 insert를 타도록 설정했다.

> ⚠️ **면접에서 정직하게 말해야 할 캐치**: `Train`/`Booking`/`User` 엔티티가 모두 `@GeneratedValue(strategy = GenerationType.IDENTITY)`를 쓰고 있는데, Hibernate는 **IDENTITY 전략에서는 JDBC 배치 insert를 사용하지 못한다**(각 insert 직후 생성된 키를 즉시 받아와야 하므로 배치로 묶을 수 없음). 즉 이 설정을 켜도 이 프로젝트의 엔티티들에는 실질적인 성능 이득이 크지 않다. 진짜로 배치 insert 이득을 보려면 `GenerationType.SEQUENCE` + `allocationSize`로 전략을 바꿔야 하는데, 이는 스키마 변경(운영 DB 마이그레이션)이 필요한 더 큰 작업이라 이번 범위에서는 반영하지 않았다. **"IDENTITY 전략과 배치 insert가 근본적으로 상충한다"는 사실을 아는 것 자체가 면접에서 어필 포인트**가 된다.

---

## 4. 이번에 발견하고 고친 버그 목록 (트러블슈팅 스토리로 활용)

### 4-1. DummyDataInitializer가 재시작마다 예매 데이터를 통째로 삭제 (Critical)
- **증상**: 서버 재배포/재시작할 때마다 사용자의 예매 내역이 전부 사라짐.
- **원인**: `existingUserCount == 0`일 때만 사용자 생성을 건너뛰는 가드는 있었지만, 기차/예매 삭제·재생성 로직에는 아무 가드가 없어서 항상 실행됨.
- **해결**: 최신 기차 데이터가 이미 필요한 날짜 범위를 커버하면 스킵하는 멱등성(idempotency) 체크 추가.
- **배운 점**: `CommandLineRunner`로 시드 데이터를 넣을 때는 반드시 "이미 존재하면 건너뛴다"는 멱등성을 고려해야 한다. 그렇지 않으면 초기화 스크립트가 곧 데이터 삭제 스크립트가 된다.

### 4-2. Function Calling 무한 재귀 위험 (High)
- **증상**: Gemini가 함수 호출을 계속 반복하며 최종 텍스트 응답을 절대 주지 않는 경우, `handleFunctionCall() → callGeminiWithTools() → processGeminiResponse() → handleFunctionCall() → ...` 재귀가 끝없이 이어질 수 있었음(StackOverflow 또는 API 비용 폭탄으로 이어질 수 있는 구조).
- **해결**: `depth` 파라미터를 추가해서 `MAX_FUNCTION_CALL_DEPTH(5)`를 넘으면 안전하게 fallback 메시지를 반환하도록 함.
- **배운 점**: LLM에게 도구(tool)를 맡길 때는 **LLM의 응답을 신뢰할 수 없는 외부 입력처럼 취급**해야 한다. "언젠가 텍스트로 답할 것"이라고 가정하면 안 되고, 최대 반복 횟수 같은 서킷 브레이커가 필요하다.

### 4-3. 대화 이력을 매 턴마다 통째로 재전송 (성능/비용 이슈)
- **증상**: 대화가 길어질수록 매 요청마다 DB의 전체 대화 이력을 불러와 Gemini에 그대로 전송 → 토큰 사용량과 응답 지연이 대화 길이에 비례해 계속 증가하고, 결국 모델의 컨텍스트 한도를 넘을 수 있음.
- **해결**: `MAX_HISTORY_MESSAGES(20)`로 최근 메시지만 잘라서 API에 전송. **DB에는 여전히 전체 이력을 저장**하므로 "히스토리 조회" 기능(`/api/chatbot/history`)은 영향 없음 — API 호출용 컨텍스트만 줄인 것.
- **배운 점**: "저장하는 데이터"와 "모델에 보내는 컨텍스트"는 분리해서 관리해야 한다. 실무에서는 이보다 더 나아가 오래된 대화를 요약(summarization)해서 컨텍스트에 포함시키는 방식도 많이 쓴다.

### 4-4. `private` 메서드의 `@Transactional`이 아무 효과가 없었음 (개념 오해 버그)
- **증상**: `processGeminiResponse()`, `handleFunctionCall()`에 `@Transactional`이 붙어 있었지만, 이 메서드들은 **같은 클래스 내부(`this`)에서 직접 호출되는 private 메서드**였음.
- **원인**: Spring의 `@Transactional`은 AOP 프록시 기반으로 동작한다. 프록시는 **외부에서 프록시 객체를 거쳐 호출될 때만** 트랜잭션을 시작/커밋한다. 클래스 내부에서 `this.someMethod()`로 호출하면(self-invocation) 프록시를 거치지 않으므로 `@Transactional`이 조용히 무시된다. 게다가 `private` 메서드는 애초에 프록시가 오버라이드할 수 없어서 AOP 적용 대상 자체가 아니다.
- **해결**: 불필요한 `@Transactional`을 제거하고, 실제 트랜잭션 경계는 이들을 호출하는 public `chat()` 메서드 하나로 명확히 함(어차피 REQUIRED 전파로 같은 트랜잭션을 공유하고 있었음).
- **배운 점**: **Spring 면접 단골 질문**. "`@Transactional`이 항상 동작하지 않는 경우 3가지"를 물으면: (1) self-invocation(자기 자신 호출), (2) `private`/`final` 메서드, (3) 체크 예외(checked exception)를 던질 때 기본적으로 롤백되지 않는 경우, 를 예로 들 수 있다.

### 4-5. Gemini 도구 스키마에 서버가 항상 덮어쓰는 `userId`를 "필수 파라미터"로 노출 (설계 버그)
- **증상**: `book_train`, `get_my_bookings`, `cancel_booking` 함수의 JSON Schema에 `userId`가 `required`로 들어 있었는데, 실제로는 `GeminiService.handleFunctionCall()`이 **JWT로 인증된 실제 사용자 ID로 항상 덮어썼음**. 모델 입장에서는 자기가 알지도 못하는 값을 필수로 채워야 하니, 사용자에게 "회원 번호가 뭐예요?"라고 되묻거나 값을 지어낼 위험이 있었음.
- **해결**: 스키마에서 `userId`를 완전히 제거. 서버가 항상 실제 값을 주입하므로 모델에게 노출할 이유가 없었음.
- **배운 점**: LLM에게 줄 도구 스키마는 **"모델이 실제로 채울 수 있는 값만" 노출**해야 한다. 서버가 어차피 덮어쓸 값을 required로 만들면 모델의 판단을 방해할 뿐이다. 이건 보안(권한 위조 방지)과 UX(불필요한 되묻기 방지)를 동시에 해결한 케이스.

### 4-6. 시스템 프롬프트의 날짜 예시가 실제 날짜와 무관하게 하드코딩 (프롬프트 버그)
- **증상**: 시스템 프롬프트에 `"'10월27일', '10/27' → " + todayStr`라는 문장이 있었는데, 이건 사실이 아니다. "10월 27일"이 "오늘"을 의미하는 건 실제로 오늘이 10월 27일인 딱 하루뿐인데, 코드가 이를 **모든 날짜에 대해 참인 규칙**처럼 모델에게 가르치고 있었다. 즉 8월에 실행되면 모델에게 "10월 27일 = 오늘(8월 X일)"이라고 잘못 학습시키는 셈.
- **해결**: 특정 날짜를 "오늘"에 매핑하는 잘못된 규칙을 지우고, "사용자가 말한 날짜는 현재 연도를 기준으로 YYYY-MM-DD로 변환하라"는 일반 규칙 + `오늘`/`내일` 같은 진짜 상대 표현만 예시로 남김.
- **배운 점**: 프롬프트에 예시를 넣을 때, **그 예시가 "우연히 참"인지 "항상 참"인지 구분**해야 한다. 날짜/시간처럼 실행 시점에 따라 달라지는 값을 프롬프트에 하드코딩하면 재현하기 어려운 버그가 된다(항상 재현되는 게 아니라 "특정 날짜에만" 재현되므로 디버깅도 어려움).

### 4-7. Gemini API 호출에 타임아웃이 없었음
- **증상**: `webClient.post()....bodyToMono(String.class).block()`에 타임아웃 설정이 전혀 없어서, Gemini API가 응답을 늦게 주거나 네트워크가 멈추면 요청 스레드가 무한정 블로킹될 수 있었음.
- **해결**: `.timeout(Duration.ofSeconds(30))` 추가.
- **배운 점**: 외부 API를 호출하는 모든 코드는 "그 API가 절대 응답하지 않으면 어떻게 될까"를 항상 가정해야 한다.

### 4-8. 프론트엔드가 배포 환경에서 챗봇을 호출할 수 없었음 (Critical, 범위 밖이지만 직결된 버그)
- **증상**: `TrainBooking_Chat.js`, `TrainBooking_Voice.js` 등에서 `fetch('http://localhost:8080/api/chatbot/chat', ...)`처럼 **백엔드 주소를 절대경로로 하드코딩**해 두었다. 로컬에서 프론트(3000)·백엔드(8080)를 각각 띄워 테스트할 때는 우연히 동작하지만, Cloudtype 등에 배포하면 **사용자의 브라우저가 자기 자신의 PC 8080 포트를 호출**하게 되어 챗봇이 100% 실패한다.
- **왜 지금까지 안 들켰나**: `build.gradle`의 `copyFrontend` 태스크가 React 빌드 결과물을 Spring Boot의 `static/` 폴더 안에 복사해서, 배포판은 프론트와 백엔드가 **같은 도메인·같은 포트**에서 서빙된다. 그런데도 코드에 `localhost:8080`이 박혀 있으면, 배포된 도메인(예: `xxx.cloudtype.app`)에서 여전히 `localhost:8080`을 호출하려 들기 때문에 깨진다.
- **해결**: 모든 `fetch` URL을 상대경로(`/api/chatbot/chat`)로 변경. 로컬 `npm start`(CRA 개발 서버, 3000번 포트) 워크플로가 깨지지 않도록 `package.json`에 `"proxy": "http://localhost:8080"`을 추가해서, 상대경로 요청이 자동으로 8080으로 프록시되게 함.
- **배운 점**: "로컬에서 잘 됐는데요?"라는 말은 배포 환경에서도 잘 된다는 뜻이 아니다. API Base URL은 절대 하드코딩하지 말고, 상대경로 + 프록시(dev) / 동일 오리진(prod) 조합이나 환경변수(`REACT_APP_API_URL`) 중 하나로 통일해야 한다.

---

## 5. 면접에서 나올 법한 질문 & 답변 포인트

**Q1. 왜 REST API 방식이 아니라 Function Calling(도구 호출)을 썼나요?**
> 단순 프롬프트만으로는 "실시간 기차 시간표"나 "내 예매 내역" 같은 최신/개인화 데이터를 모델이 알 수 없다(모델은 학습 시점 지식만 가짐 + hallucination 위험). Function Calling을 쓰면 모델이 "이 질문엔 실제 DB 조회가 필요하다"고 판단해서 정해진 스키마의 함수를 호출하도록 유도하고, 서버가 그 함수를 실제로 실행해서 **진짜 데이터**를 모델에게 돌려준다. 이렇게 하면 모델이 가짜 기차 시간을 지어내는 걸 막을 수 있다.

**Q2. 사용자가 다른 사람의 예매를 취소하도록 모델에게 요청하면 어떻게 막나요?**
> 모델이 함수 호출 시 준 `userId`(있다면)를 신뢰하지 않고, `handleFunctionCall()`에서 **JWT로 인증된 실제 로그인 사용자의 ID로 항상 덮어쓴다**. 추가로 `BookingService.cancelBooking()`에서도 `booking.getUser().getId().equals(userId)`로 소유권을 한 번 더 검증한다(서비스 레이어 방어 + 컨트롤러 레이어 방어의 이중 체크).

**Q3. 대화 이력은 어떻게 관리하나요? 무한정 쌓이면 어떻게 되나요?**
> DB(`ChatMessage`)에는 전체 이력을 영구 저장해서 `/history` API로 조회 가능하게 하고, 실제 Gemini API 호출 시에는 최근 N개(20개)만 잘라서 보낸다. 이렇게 컨텍스트 크기를 관리하지 않으면 대화가 길어질수록 토큰 비용과 지연시간이 계속 증가하고, 결국 모델의 컨텍스트 한도를 초과해 에러가 난다.

**Q4. Gemini가 함수 호출을 계속 반복하면서 응답을 안 주면 어떻게 되나요?**
> `handleFunctionCall → callGeminiWithTools → processGeminiResponse`가 서로를 재귀 호출하는 구조라 원래는 무한 루프 위험이 있었다. `depth` 카운터로 최대 5회까지만 반복하도록 제한하고, 초과 시 안전한 안내 메시지를 반환하도록 고쳤다.

**Q5. WebClient는 왜 썼고, RestTemplate과 차이는 무엇인가요?**
> `RestTemplate`은 Spring 5부터 유지보수 모드(신규 기능 추가 안 됨)이고, 논블로킹 I/O를 지원하지 않는다. `WebClient`는 Spring WebFlux의 리액티브 HTTP 클라이언트로, 이 프로젝트처럼 서블릿 기반 MVC 앱에서도 "외부 API를 호출하는 클라이언트"로만 가져다 쓸 수 있다(`spring-boot-starter-webflux` 의존성만 추가). 다만 여기서는 `.block()`으로 동기 호출하듯 쓰고 있어서 리액티브의 이점(백프레셔, 논블로킹)을 완전히 살리진 못한다 — MVC 컨트롤러 스레드에서 쓰는 거라 `.block()` 자체는 안전하지만, 진짜 논블로킹으로 가려면 컨트롤러도 `Mono<String>`을 반환하는 구조로 바꿔야 한다는 점은 알아둘 것.

**Q6. Gson을 쓴 이유는? Jackson과 차이는?**
> Spring Boot는 기본적으로 Jackson을 내장하지만, 이 프로젝트에서는 Gemini 응답의 동적 JSON 구조(`Map<String, Object>`로 자유롭게 다루기)를 다루기 편해서 Gson을 별도로 추가했다. Jackson은 어노테이션 기반 매핑과 Spring 통합(`@RequestBody` 자동 역직렬화)에 강하고, Gson은 스키마가 고정되지 않은 JSON을 `JsonObject`/`Map`으로 유연하게 파싱할 때 코드가 더 간결하다. (실무에서는 한 프로젝트에 JSON 라이브러리를 두 개 쓰는 건 지양하는 게 맞고, 이 부분은 "일관성 측면에서 개선 여지가 있다"고 솔직히 말할 수 있는 포인트다.)

**Q7. `CommandLineRunner`로 더미 데이터를 넣는 방식의 장단점은?**
> 장점: 별도 마이그레이션 도구 없이 재현 가능한 시드 데이터를 앱 기동만으로 보장, 로컬 개발/데모 환경 세팅이 빠름. 단점: 멱등성을 직접 챙기지 않으면(이번에 발견한 버그처럼) 재시작마다 데이터가 초기화되는 사고로 이어질 수 있고, 데이터 양이 많아지면 부팅 시간이 늘어난다. 실무에서는 Flyway/Liquibase 같은 마이그레이션 도구 + 별도 `dev`/`test` 프로파일 전용 시더를 분리하는 방식을 더 권장한다.

**Q8. `gemini.api.key=${gemini.api.key}` 같은 설정이 실제로 동작하는 이유는?**
> Spring Boot의 `Environment`는 `${...}` 플레이스홀더를 해석할 때 OS 환경변수를 담은 `SystemEnvironmentPropertySource`도 조회 대상에 포함하는데, 이 프로퍼티 소스는 `gemini.api.key` 같은 이름을 `GEMINI_API_KEY`(대문자 + 언더스코어)로 자동 변환해서 찾아준다(relaxed binding). 그래서 자기 자신을 참조하는 것처럼 보이는 표기가 실제로는 환경변수 `GEMINI_API_KEY`를 가리켜서 우연히 동작한다. 다만 가독성이 나빠서 `${GEMINI_API_KEY}`로 명시적으로 바꿨다.

---

## 6. 더 공부하면 좋을 개념 (심화)

- **Spring AOP 프록시의 한계**: JDK 동적 프록시 vs CGLIB, self-invocation 문제, `@Transactional`/`@Async`/`@Cacheable`이 똑같이 이 문제를 겪는다는 것.
- **Hibernate 배치 처리와 ID 생성 전략의 관계**: `IDENTITY` vs `SEQUENCE` vs `TABLE`, 왜 `IDENTITY`가 배치 insert와 상충하는지.
- **JWT 인증 흐름**: `JwtAuthenticationFilter`(요청마다 토큰 검증) → `SecurityContextHolder`에 인증 객체 저장 → 컨트롤러에서 `@AuthenticationPrincipal`로 꺼내 쓰는 전체 흐름을 도식으로 그릴 수 있어야 한다.
- **LLM Function Calling 프로토콜 공통 패턴**: OpenAI의 `tools`/`tool_calls`, Anthropic의 MCP(Model Context Protocol), Gemini의 `functionDeclarations` — 이름은 달라도 "모델이 스키마를 보고 호출할 함수를 고른다 → 서버가 실행한다 → 결과를 다시 모델에 준다"는 구조는 동일하다.
- **N+1 문제와 `JOIN FETCH`**: `BookingRepository.findAllByUserIdWithDetails()`가 `JOIN FETCH b.user, b.train`을 쓰는 이유(지연 로딩으로 인한 N+1 방지)를 설명할 수 있어야 한다.
- **프롬프트 엔지니어링에서 "결정적이지 않은 예시"의 위험성**: 오늘 이 프로젝트에서 겪은 "10월 27일 = 오늘" 버그처럼, 실행 시점에 따라 참/거짓이 바뀌는 값을 프롬프트에 예시로 못 박으면 안 된다는 원칙.

---

## 7. 알려진 한계 (아직 남아있는 개선 여지 — 정직하게 인지해두기)

- Gson과 Jackson이 프로젝트에 공존한다. 장기적으로는 하나로 통일하는 게 유지보수에 좋다.
- `ChatbotController.getHistory()`와 `GeminiService`에 JSON 파싱 로직(role별로 text 뽑아내기)이 중복되어 있다. 공용 매퍼로 추출하면 더 깔끔해진다.
- Gemini/STT 호출 실패 시 원본 예외 메시지(`e.getMessage()`)를 그대로 사용자에게 노출하고 있다 — 내부 구현 정보 노출 관점에서, 실무라면 사용자에게는 일반 메시지만 보여주고 상세는 서버 로그에만 남기는 편이 안전하다.
- Hibernate `IDENTITY` 전략 때문에 이번에 추가한 배치 insert 설정이 `DummyDataInitializer`의 저장 성능을 실제로 크게 개선하지는 못한다(3장의 캐치 참고). `SEQUENCE` 전략으로 옮기는 건 스키마 변경이 필요해 이번 범위에서는 보류했다.
