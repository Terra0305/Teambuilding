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
- 2025-01-01부터 "오늘+90일"까지, 매일 용산↔광주송정 / 서울↔광주송정 / 서울↔부산 노선의 KTX를 **하루 정확히 10편**(상·하행 + 일부 노선의 심야편 포함) 생성해서 DB에 넣는다. 최초 실행 시점 기준으로 계산하면 700일 이상 × 10편이라 **7,000건 이상**이 한 번에 생성된다(90일치가 아니라 2025-01-01부터 전부라는 점에 주의).
- 최초 실행 시 테스트 계정(`user1` / `password123`)도 함께 생성한다.

### 이번에 고친 버그 — 그리고 "고쳤다"고 생각한 것도 사실은 안 고쳐져 있었다
원래 코드는 **앱을 재시작할 때마다 무조건** `bookingRepository.deleteAll()` → `trainRepository.deleteAll()` → 재생성을 실행했다. 배포 서버가 재시작될 때마다(배포, 장애 복구, 스케일링 등) **실제 사용자가 만든 예매 내역까지 전부 삭제**되는 심각한 버그였다.

**1차 수정(불완전했음)**: "가장 마지막 기차 날짜가 `오늘+90일`보다 이전이면 재생성"하는 가드를 추가했었다.

```java
// 처음에 짰던, 결함이 있던 버전
Optional<Train> latestTrain = trainRepository.findTopByOrderByDepartureTimeDesc();
boolean needsRegeneration = latestTrain.isEmpty()
        || latestTrain.get().getDepartureTime().toLocalDate().isBefore(requiredEndDate); // requiredEndDate = 오늘+90일
if (needsRegeneration) {
    bookingRepository.deleteAll();
    trainRepository.deleteAll();
    // ... 2025-01-01부터 다시 전부 생성
}
```

그런데 `requiredEndDate`(=오늘+90일)는 **매일 하루씩 앞으로 밀리는 값**인 반면, `latestTrain`의 날짜는 한 번 생성되면 고정된다. 그래서 **날짜가 하루라도 바뀐 뒤에 재시작하면** `latestTrain의 날짜 < requiredEndDate`가 다시 참이 되어 **또 전체 삭제·재생성이 트리거**됐다 — 사실상 "같은 날 안에서만" 안전했을 뿐, 원래 버그(재시작마다 예매 삭제)가 하루 간격으로 그대로 재발하는 구조였다. 코드 리뷰 중 이 문제를 다시 발견하고서야 완전히 고쳤다.

**최종 수정**: 삭제 자체를 아예 없앴다. 기존 데이터는 절대 건드리지 않고, 부족한 **미래 날짜만 증분(incremental)으로 추가 생성**하도록 바꿨다.

```java
Optional<Train> latestTrain = trainRepository.findTopByOrderByDepartureTimeDesc();
LocalDate generateFrom;
if (latestTrain.isEmpty()) {
    generateFrom = SEED_START_DATE;               // 최초 실행: 처음부터 전체 생성
} else {
    LocalDate latestDate = latestTrain.get().getDepartureTime().toLocalDate();
    if (!latestDate.isBefore(requiredEndDate)) {
        return;                                    // 이미 충분함: 아무것도 하지 않음
    }
    generateFrom = latestDate.plusDays(1);         // 부족한 미래 날짜만 이어서 생성
}
// generateFrom ~ requiredEndDate 만큼만 생성해서 저장 (삭제는 어디에도 없음)
```

이제는 `deleteAll()` 호출 자체가 코드에서 사라졌기 때문에, **어떤 시점에 재시작하든 기존 Train/Booking이 삭제될 가능성이 원천적으로 없다.** `BookingRepository` 의존성도 더 이상 필요 없어져 제거했다.

### 추가로 적용한 최적화
`spring.jpa.properties.hibernate.jdbc.batch_size=50` 등을 `application.properties`에 추가해서 최초 실행 시의 대량 `saveAll()`(7,000건 이상)이 JDBC 배치 insert를 타도록 설정했다.

> ⚠️ **면접에서 정직하게 말해야 할 캐치**: `Train`/`Booking`/`User` 엔티티가 모두 `@GeneratedValue(strategy = GenerationType.IDENTITY)`를 쓰고 있는데, Hibernate는 **IDENTITY 전략에서는 JDBC 배치 insert를 사용하지 못한다**(각 insert 직후 생성된 키를 즉시 받아와야 하므로 배치로 묶을 수 없음). 즉 이 설정을 켜도 이 프로젝트의 엔티티들에는 실질적인 성능 이득이 크지 않다. 진짜로 배치 insert 이득을 보려면 `GenerationType.SEQUENCE` + `allocationSize`로 전략을 바꿔야 하는데, 이는 스키마 변경(운영 DB 마이그레이션)이 필요한 더 큰 작업이라 이번 범위에서는 반영하지 않았다. **"IDENTITY 전략과 배치 insert가 근본적으로 상충한다"는 사실을 아는 것 자체가 면접에서 어필 포인트**가 된다.

---

## 4. 이번에 발견하고 고친 버그 목록 (트러블슈팅 스토리로 활용)

### 4-1. DummyDataInitializer가 재시작마다 예매 데이터를 통째로 삭제 (Critical, 2단계로 고쳐진 버그)
- **증상**: 서버 재배포/재시작할 때마다 사용자의 예매 내역이 전부 사라짐.
- **원인**: `existingUserCount == 0`일 때만 사용자 생성을 건너뛰는 가드는 있었지만, 기차/예매 삭제·재생성 로직에는 아무 가드가 없어서 항상 실행됨.
- **1차 해결(불완전)**: "최신 기차 데이터가 오늘+90일까지 커버하면 스킵"하는 멱등성 체크를 추가했다. 그런데 `오늘+90일`은 매일 밀리는 값이라, **날짜가 하루만 지나도 조건이 다시 거짓이 되어 또 전체 삭제·재생성이 발생**했다 — 즉 "재시작마다 삭제"가 "날짜가 바뀐 뒤 재시작마다 삭제"로 완화됐을 뿐, 근본적으로는 안 고쳐져 있었다.
- **최종 해결**: 삭제 로직을 통째로 제거하고, 기존 데이터를 유지한 채 부족한 미래 날짜만 증분 생성하도록 재설계. 이제는 `deleteAll()` 자체가 코드에 없어서 어떤 시점에 재시작해도 데이터가 사라질 수 없다.
- **배운 점**: (1) `CommandLineRunner`로 시드 데이터를 넣을 때는 "이미 존재하면 건너뛴다"는 멱등성이 필요하다는 것, 그리고 (2) **"오늘"처럼 시간에 따라 움직이는 기준값을 멱등성 조건에 쓸 때는, 그 기준값이 재실행 시점마다 달라질 수 있다는 것까지 감안해야 진짜 멱등성**이라는 것 — 1차 수정에서 바로 이 부분을 놓쳤었다.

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

## 7. 직접 주석 달아보며 공부하기 좋은 코드 위치

AI 도움으로 빠르게 완성한 코드일수록, **한 줄씩 "이게 왜 이렇게 되어 있지?"를 이해하고 넘어가는 연습**이 제일 남는다. 아래는 그러기 좋은 지점들을 난이도 순으로 정리한 것이다. 각 질문 밑에 **정답 설명**을 바로 붙여놨으니, 코드를 파일에서 직접 펼쳐놓고 한 줄씩 대조하면서 읽으면 된다. 이해가 된 문장은 실제로 그 줄 위에 `//` 주석으로 옮겨 적어보는 걸 추천한다 — 손으로 쳐본 설명이 제일 오래 남는다.

### 7-1. `GeminiService.java` — `chat()` (51~82행)
```java
@Transactional
public String chat(String userMessage, Long userId) {
    try {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found"));

        List<ChatMessage> dbHistory = chatMessageRepository.findByUserIdOrderByCreatedAtAsc(userId);
        List<Map<String, Object>> conversationHistory = dbHistory.stream()
                .skip(Math.max(0, dbHistory.size() - MAX_HISTORY_MESSAGES))
                .map(msg -> gson.<Map<String, Object>>fromJson(msg.getContent(), Map.class))
                .collect(Collectors.toCollection(ArrayList::new));
        ...
```

**Q. `@Transactional`이 왜 붙어 있을까?**
`@Transactional`은 "이 메서드 안에서 일어나는 DB 작업들을 하나의 묶음(트랜잭션)으로 처리해라"는 뜻이다. 이 메서드 안에서는 `chatMessageRepository.save(...)`가 최소 3번(유저 메시지 저장 + 나중에 모델 응답 저장 + 함수 호출이 있으면 함수 응답 저장) 일어난다. `@Transactional`이 없으면 각각의 `save()`가 독립적으로 즉시 커밋되는데, 만약 두 번째 저장 도중에 네트워크 오류 등으로 예외가 터지면 "유저 메시지는 저장됐는데 모델 응답은 저장 안 된" 반쪽짜리 대화 이력이 DB에 남는다. `@Transactional`로 묶으면 중간에 예외가 나는 순간 **전부 롤백**되어 이런 반쪽 데이터가 안 생긴다.

**Q. `.skip(Math.max(0, dbHistory.size() - MAX_HISTORY_MESSAGES))`는 뭘 하는 코드일까?**
`MAX_HISTORY_MESSAGES`는 20이다(37행). 만약 `dbHistory.size()`가 5(대화를 5번밖에 안 했다)라면 `5 - 20 = -15`가 되는데, `Stream.skip()`에 음수를 넣으면 `IllegalArgumentException`이 터진다. 그래서 `Math.max(0, -15)`로 **0 밑으로 안 내려가게 막아주는 것**이다 — "대화가 20개보다 적으면 아예 skip 안 하고(0개 건너뛰기 = 전부 사용), 20개보다 많으면 오래된 것부터 skip해서 최근 20개만 남긴다"는 뜻. 이게 없으면 대화를 20번 미만으로 한 사용자는 챗봇을 쓸 때마다 에러가 났을 것이다.

**Q. `catch (WebClientResponseException e)`와 `catch (Exception e)`를 왜 나눠놨을까?**
`WebClientResponseException`은 Gemini API 서버가 **HTTP 에러 상태코드(4xx, 5xx)로 응답했을 때**만 터지는 구체적인 예외다 — 상태코드(`e.getStatusCode()`)와 실제 에러 응답 본문(`e.getResponseBodyAsString()`)까지 꺼내볼 수 있어서, "API 키가 잘못됐다", "요청 형식이 틀렸다" 같은 걸 로그로 정확히 남길 수 있다. 그 아래 `catch (Exception e)`는 그 외 나머지 전부(네트워크 자체가 끊김, JSON 파싱 실패, NullPointerException 등)를 잡는 안전망이다. 구체적인 예외를 먼저 잡고 포괄적인 예외를 나중에 잡는 건 Java의 기본 관례다(반대로 쓰면 컴파일 에러가 난다).

### 7-2. `GeminiService.java` — `callGeminiWithTools()` (94~178행)
Gson의 `JsonObject`/`JsonArray`를 손으로 하나씩 쌓아서 Gemini REST API가 요구하는 JSON을 만드는 부분이다.

**Q. 이 코드가 최종적으로 만드는 JSON은 어떤 모양일까?**
아래처럼 중첩된 구조다. 코드의 `requestBody.add(...)` 호출들을 하나씩 따라가 보면 이 그림이 그대로 만들어지는 걸 볼 수 있다.
```json
{
  "contents": [ /* 지금까지의 대화 이력 (user/model/function 메시지들) */ ],
  "tools": [
    { "functionDeclarations": [
        { "name": "search_trains", "description": "...", "parameters": {...} },
        { "name": "book_train", "description": "...", "parameters": {...} }
    ] }
  ],
  "systemInstruction": {
    "parts": [ { "text": "You are a train booking assistant..." } ]
  }
}
```
`tools` → `toolsWrapper`(=`functionDeclarations`를 감싸는 객체) → `functionDeclarations`(배열) 순서로 3단계가 겹쳐 있는 이유는, 이게 Gemini API가 **강제하는 고정된 스펙**이기 때문이다(우리가 임의로 단순화할 수 없다).

**Q. `tool.getParameters()`는 어디서 오는 값일까?**
`mcpService.getAvailableTools()`가 `MCPTool.java`의 `searchTrains()`, `bookTrain()`, `getMyBookings()`, `cancelBooking()` 4개 정적 메서드가 만든 객체들을 리스트로 반환한다(`MCPService.java` 맨 아래 `getAvailableTools()` 참고). 각 `MCPTool` 객체의 `parameters` 필드가 곧 JSON Schema이고, 이게 그대로 `func.add("parameters", ...)`에 들어간다. 즉 **"모델이 호출할 수 있는 함수 목록"의 진짜 원본은 `MCPTool.java`**다.

**Q. 116~161행의 긴 프롬프트에서 "규칙"과 "예시"를 어떻게 구분할까?**
"CRITICAL INSTRUCTIONS", "Common Korean relative dates", "WORKFLOW" 로 시작하는 문단들은 **모델이 항상 따라야 하는 규칙**이다. 반면 "Example 1", "Example 2"로 시작하는 문단은 **패턴 하나를 보여주는 참고용 예시**일 뿐, 그 안의 구체적인 값(`'10월11일'`, `date='2025-10-11'`)은 실제 규칙이 아니다. 예전 버그는 예시 자리에 있어야 할 "10월27일"이라는 구체적 날짜가 3번 "규칙" 목록 안에 `"'10월27일', '10/27' → " + todayStr`처럼 **일반 규칙인 것처럼** 섞여 들어가 있었던 것이다(지금은 수정됨). 프롬프트를 쓸 때는 "이 문장이 언제나 참인가, 아니면 오늘 하루만 우연히 참인가"를 항상 구분해야 한다.

**Q. API 키를 URL에 그대로 넣는 게(`...generateContent?key=%s`) 왜 위험할까?**
URL(특히 쿼리 파라미터)은 서버 접근 로그, 프록시 로그, 브라우저 히스토리, 그리고 중간에 거치는 CDN/로드밸런서 로그에 **평문으로 고스란히 남는 경우가 많다**. 반면 HTTP 요청 헤더(Gemini는 `x-goog-api-key` 헤더도 지원)로 보내면 이런 일반 접근 로그에는 보통 남지 않는다(단, 헤더도 절대 안전한 건 아니고, 별도 로깅 설정에 따라 다르다). 이 프로젝트는 데모/학습용이라 크게 문제되진 않지만, 실무에서는 "민감한 값을 URL에 넣지 않는다"는 원칙을 지키는 게 안전하다.

### 7-3. `GeminiService.java` — `processGeminiResponse()` / `handleFunctionCall()` (183~246행)
이 프로젝트에서 **가장 중요한 재귀 구조**다.

**Q. 사용자가 "부산 가는 기차 검색하고 바로 예매해줘"라고 하면 `depth`는 어떻게 움직일까?**
1. `chat()`이 `processGeminiResponse(..., depth=0)`을 최초 호출.
2. Gemini가 아직 검색을 안 했으니 `functionCall: search_trains`를 반환 → `depth(0) < 5`라서 `handleFunctionCall(..., depth=0)` 실행 → 검색 결과를 다시 Gemini에 보내고 `processGeminiResponse(..., depth=1)`을 재귀 호출.
3. Gemini가 이번엔 `functionCall: book_train`을 반환 → `depth(1) < 5`라서 `handleFunctionCall(..., depth=1)` 실행 → 예매 처리 결과를 다시 Gemini에 보내고 `processGeminiResponse(..., depth=2)` 재귀 호출.
4. Gemini가 이제 더 부를 함수가 없으니 `"예매가 완료되었습니다"` 같은 **텍스트**를 반환 → `firstPart.has("text")`가 참이 되어(209행) 재귀가 끝나고 최종 답변이 사용자에게 나간다.
즉 **함수 호출 하나당 depth가 1씩 증가**하며, 5번 넘게 반복되면(버그였던 케이스) 202~205행의 가드가 강제로 멈춰준다.

**Q. `argsMap.put("userId", userId.doubleValue())`에서 왜 하필 `double`로 바꿀까?**
Gson으로 JSON을 `Map<String, Object>`로 파싱하면(예: `gson.fromJson(json, Map.class)`), JSON의 숫자는 **기본적으로 전부 `java.lang.Double`로 들어온다**(JSON 자체에는 int/long/double 구분이 없고 그냥 "숫자"이기 때문에, Gson이 `Map`처럼 타입이 정해지지 않은 자리에서는 안전하게 `Double`을 기본값으로 쓴다). 이 `argsMap`은 나중에 다시 JSON으로 직렬화되어 Gemini에게 함수 실행 결과로 전달되므로, 여기서도 같은 타입 규칙(Double)을 맞춰준 것이다. 반대편에서 이 값을 받는 `MCPService.toLong()`을 보면 `value instanceof Number`일 때 `((Number) value).longValue()`로 다시 `Long`으로 되돌리는 걸 볼 수 있다 — **"Double로 들어왔다가 다시 Long으로 변환되는 왕복"**이 이 코드베이스에서 반복되는 패턴이다.

**Q. Gemini 응답에 `functionCall`도 `text`도 없으면 어떻게 될까?**
213행의 `return "응답 파싱 실패"`로 떨어진다. Gemini의 정상적인 응답이라면 항상 `text`나 `functionCall` 둘 중 하나는 있어야 하므로, 이건 "혹시 모를 이상 응답"에 대한 최후 방어선이다.

### 7-4. `chatbot/mcp/MCPService.java` — `executeTool()`
`switch (toolName) { case "search_trains" -> ... }` 형태의 **Java 14+ switch 표현식(화살표 문법)**을 쓰고 있다.

**Q. 옛날 `switch (x) { case "a": ...; break; }` 문법과 뭐가 다를까?**
옛날 문법은 `break`를 빼먹으면 그 case의 코드를 실행한 뒤 **바로 아래 case까지 이어서 실행**해버리는 "fall-through" 버그가 아주 흔했다. 화살표(`->`) 문법은 각 `case`가 독립된 블록이라 애초에 fall-through가 **문법적으로 불가능**하다(넘어갈 수가 없다). 게다가 이 코드처럼 `String result = switch (toolName) { ... };`처럼 **switch 자체가 값을 만들어내는 표현식**으로도 쓸 수 있어서, "case마다 변수에 값을 대입하고 break"하던 반복 패턴이 사라진다.

**Q. `searchTrains()` 같은 각 메서드가 왜 자기 안에서 또 try-catch를 하고 있을까?**
만약 여기서 예외를 그냥 던지면(catch 안 하면), 이 예외는 호출한 쪽인 `GeminiService.handleFunctionCall()`의 `mcpService.executeTool(...)` 호출까지 튀어오르고, 거기도 못 잡으면 결국 `chat()`의 `catch (Exception e)`(80행)까지 올라가서 **"오류: ..."라는 문자열이 챗봇 전체의 답변이 되어버린다**. 반면 여기서 미리 잡아서 `{"error": "..."}` 같은 **정상적인 JSON 결과 형태로 돌려주면**, 이게 다시 Gemini에게 "함수 실행 결과"로 전달되고, Gemini가 이 에러 내용을 이해해서 사용자에게 "죄송합니다, 해당 조건의 기차를 찾을 수 없습니다" 같은 **자연스러운 한국어 문장으로 바꿔서 설명**해줄 수 있다. 즉 이중 try-catch는 "에러도 Gemini가 자연어로 다듬어서 보여주게 하려는" 의도적인 설계다.

**Q. `toLong(Object value)`는 왜 이렇게 여러 타입을 다 처리할까?**
바로 위에서 설명했듯 Gemini가 보내는 숫자는 보통 `Double`로 역직렬화되지만, 혹시 다른 경로로 `String`("123") 형태의 숫자가 들어올 가능성까지 대비해서 `Number`, `String`, 그 외 타입을 각각 처리하도록 방어적으로 짜여 있다. "들어올 수 있는 타입을 100% 확신할 수 없을 때는 여러 케이스를 다 처리해준다"는 방어적 프로그래밍의 전형적인 예다.

### 7-5. `chatbot/mcp/MCPTool.java` — 정적 팩토리 메서드들

**Q. `Map.of("type", "object", "properties", Map.of(...), "required", new String[]{...})`는 무엇을 흉내 낸 걸까?**
이건 **JSON Schema**라는, "JSON 데이터의 구조가 어때야 하는지"를 JSON으로 표현하는 표준 형식을 그대로 흉내 낸 것이다. `type: "object"`(객체다), `properties: {...}`(어떤 필드들이 있는지), `required: [...]`(그중 필수 필드가 뭔지) — Gemini뿐 아니라 OpenAI 등 다른 LLM들의 function calling도 거의 동일한 형식을 쓴다. 즉 이 코드는 "Gemini야, `search_trains`라는 함수를 부르려면 `origin`, `destination`, `date`라는 문자열 파라미터가 다 필요해"라고 **JSON으로 명세서를 써준 것**이다.

**Q. `bookTrain()`은 왜 `userId`가 파라미터 목록에 없을까?**
서버(`GeminiService.handleFunctionCall()`)가 함수 호출을 실행하기 직전에 **JWT로 인증된 실제 로그인 사용자의 ID로 항상 덮어쓰기 때문**이다(4-5번 버그 참고). 만약 `userId`를 여기 스키마에 다시 넣는다면, Gemini는 자기가 알지도 못하는 값을 "필수"로 채워야 한다고 착각해서 사용자에게 "회원 번호가 뭔가요?"라고 엉뚱하게 되묻거나, 없는 값을 지어내려는 시도를 할 수 있다. 게다가 보안적으로도, 모델이 만든 `userId`를 그대로 믿고 실행하면 **다른 사람 계정을 사칭한 예매/취소**가 가능해지는 심각한 취약점이 된다. 그래서 "모델이 알 수 없고, 몰라도 되는 값은 애초에 스키마에서 빼버린다"는 원칙을 적용한 것이다.

### 7-6. `DummyDataInitializer.java` — `run()`의 멱등성 체크 (버그를 두 번 겪고 나서야 제대로 고친 부분)
```java
Optional<Train> latestTrain = trainRepository.findTopByOrderByDepartureTimeDesc();
LocalDate generateFrom;
if (latestTrain.isEmpty()) {
    generateFrom = SEED_START_DATE;
} else {
    LocalDate latestDate = latestTrain.get().getDepartureTime().toLocalDate();
    if (!latestDate.isBefore(requiredEndDate)) {
        return; // 이미 충분함
    }
    generateFrom = latestDate.plusDays(1);
}
```

**Q. `latestTrain.isEmpty()`가 참이 되는 경우는 언제일까?**
`Train` 테이블에 행이 **단 하나도 없을 때**다. 실제로는 앱을 맨 처음(DB가 완전히 비어있는 상태에서) 띄웠을 때 딱 한 번 이 경우에 해당한다.

**Q. 원래는 "삭제 후 전체 재생성" 방식이었는데, 왜 "부족한 부분만 추가" 방식으로 바꿨을까?**
처음엔 `latestTrain의 날짜 < 오늘+90일`이면 기존 데이터를 전부 지우고 다시 만드는 방식이었다. 그런데 `오늘+90일`은 **매일 하루씩 앞으로 밀리는 값**이라서, 데이터를 만든 다음 날 재시작하기만 해도 저 조건이 다시 참이 되어 **또 전체 삭제가 일어났다** — "재시작마다 예매가 사라지는 버그"를 고쳤다고 생각했는데, 실제로는 "날짜가 바뀐 뒤 재시작하면 사라지는 버그"로 이름만 바뀐 셈이었다. 이 문제를 코드 리뷰 중에 발견하고, 아예 **삭제 로직 자체를 없애고** "부족한 미래 날짜만 이어서 추가하는" 방식으로 다시 설계했다 — `latestDate.plusDays(1)`부터 시작해서 딱 모자란 만큼만 생성하고 저장한다. 이러면 언제 재시작하든 기존 데이터를 지울 이유 자체가 없다.

**Q. `trainNumber`가 중복될 수 있을까?**
`String.format("%s_%02d%02d_%02d%02d", type, date.getMonthValue(), date.getDayOfMonth(), deptHour, deptMin)`을 보면, `type`이 전부 `"KTX"`로 고정이고 월/일/출발시각만으로 번호를 만든다. 지금 코드는 노선마다 출발 시각이 겹치지 않도록 신경 써서 배치해놨지만(예: 서울→부산은 08:30, 서울→광주송정은 10:00), 만약 나중에 노선을 추가하다가 **우연히 같은 날 같은 시각에 출발하는 두 노선**이 생기면 `trainNumber`가 똑같아진다. 이건 지금 당장 터진 버그는 아니지만, "노선을 늘릴 때 조심해야 할 잠재적 함정"으로 알아두면 좋다.

### 7-7. `chatbot/ChatMessage.java` + `ChatMessageRepository.java`

**Q. `@ManyToOne(fetch = FetchType.LAZY)`는 왜 `EAGER`가 아니라 `LAZY`일까?**
`LAZY`는 "실제로 `msg.getUser()`를 호출하는 순간에만 User를 추가로 조회해라", `EAGER`는 "ChatMessage를 조회할 때마다 무조건 User도 같이 조회해라"라는 뜻이다. 이 프로젝트에서 대화 이력을 다룰 때(`GeminiService.chat()`, `ChatbotController.getHistory()`)는 `msg.getContent()`, `msg.getRole()`만 쓰고 `msg.getUser()`는 거의 안 쓴다. `EAGER`로 해두면 대화 이력 20개를 불러올 때마다 User 테이블까지 매번 불필요하게 조인하게 되어 느려진다. **"실제로 안 쓸 가능성이 높은 연관 데이터는 LAZY로 미뤄둔다"**가 기본 원칙이다.

**Q. `findByUserIdOrderByCreatedAtAsc(Long userId)`는 실제로 어떤 SQL이 될까?**
Spring Data JPA는 이런 "메서드 이름 자체"를 분석해서 자동으로 쿼리를 만들어준다. 대략 다음과 같은 SQL로 변환된다.
```sql
SELECT * FROM chat_messages WHERE user_id = ? ORDER BY created_at ASC
```
`application-dev.properties`에 있는 `spring.jpa.show-sql=true`를 켜고 앱을 실제로 실행해보면, 콘솔에 이 실제 SQL이 그대로 찍히는 걸 눈으로 확인할 수 있다. 한 번 직접 켜서 비교해보는 걸 추천한다 — "메서드 이름 → SQL" 감을 잡는 데 제일 좋은 방법이다.

### 7-8. `chatbot/ChatbotController.java` — `getHistory()`

**Q. `GeminiService`와 뭐가 중복돼 있을까?**
`GeminiService.processGeminiResponse()`는 **방금 막 도착한 Gemini 응답**에서 `parts[0]`을 꺼내 `text`인지 `functionCall`인지 구분한다. `ChatbotController.getHistory()`는 **DB에 이미 저장된 과거 `ChatMessage`들**을 다시 꺼내서, 마찬가지로 `parts[0]`을 보고 `text`가 있는 것만 화면에 보여줄 형태로 뽑아낸다. **"parts 배열에서 text를 꺼낸다"는 파싱 로직 자체는 거의 동일**한데, 코드는 두 파일에 따로따로 복사돼 있다(하나는 Gson `JsonObject`로, 하나도 마찬가지로 Gson으로).

**Q. 이걸 하나로 합치면 어떻게 될까?**
예를 들어 `ChatMessageMapper.toDisplayText(ChatMessage msg)` 같은 공용 메서드를 하나 만들어서, "저장된 JSON 문자열을 받아 화면에 보여줄 텍스트(또는 null)를 돌려준다"는 역할을 한 곳에만 두고 두 클래스에서 재사용하면 중복이 사라진다. 지금 당장 동작에 문제가 있는 건 아니지만, 로직이 두 군데로 흩어져 있으면 나중에 파싱 규칙을 하나 바꿀 때 **두 파일을 동시에 고쳐야 한다는 걸 깜빡하기 쉬운 것**이 이런 중복 코드의 전형적인 위험이다.

---

## 8. 알려진 한계 (아직 남아있는 개선 여지 — 정직하게 인지해두기)

- Gson과 Jackson이 프로젝트에 공존한다. 장기적으로는 하나로 통일하는 게 유지보수에 좋다.
- `ChatbotController.getHistory()`와 `GeminiService`에 JSON 파싱 로직(role별로 text 뽑아내기)이 중복되어 있다. 공용 매퍼로 추출하면 더 깔끔해진다.
- Gemini/STT 호출 실패 시 원본 예외 메시지(`e.getMessage()`)를 그대로 사용자에게 노출하고 있다 — 내부 구현 정보 노출 관점에서, 실무라면 사용자에게는 일반 메시지만 보여주고 상세는 서버 로그에만 남기는 편이 안전하다.
- Hibernate `IDENTITY` 전략 때문에 이번에 추가한 배치 insert 설정이 `DummyDataInitializer`의 저장 성능을 실제로 크게 개선하지는 못한다(3장의 캐치 참고). `SEQUENCE` 전략으로 옮기는 건 스키마 변경이 필요해 이번 범위에서는 보류했다.
