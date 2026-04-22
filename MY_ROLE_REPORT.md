# 기여 내용 정리 보고서

## 1. 담당 역할 개요

프로젝트에서 제가 맡은 핵심 역할은 두 가지였습니다.

첫째, 실제 코레일톡이나 티머니 같은 예매 서비스 느낌이 나도록 서버 실행 시점 기준으로 기차 데이터를 자동 생성하는 기능을 구현했습니다.

둘째, Gemini API를 연동해 사용자가 자연어로 기차를 검색하고 예매 흐름을 이어갈 수 있도록 챗봇 기능을 구현했습니다. 단순히 답변만 하는 챗봇이 아니라, 실제 백엔드의 검색/예매/조회/취소 로직을 호출하도록 연결한 것이 핵심입니다.

---

## 2. 내가 구현한 기능이 들어간 주요 파일

### 2-1. 서버 시간 기준 기차 데이터 자동 생성

파일: [DummyDataInitializer.java](/Users/parksungmin/Workspace/Teambuilding/Teambuilding/backend/demo/src/main/java/com/example/demo/DummyDataInitializer.java:16)

이 파일은 애플리케이션 실행 시 자동으로 동작하는 초기 데이터 생성 로직입니다.

### 이 파일에서 한 일

- `CommandLineRunner`를 사용해 서버 시작 시 자동 실행되도록 구성
- DB에 기차 데이터가 없을 때만 더미 기차 데이터를 생성하도록 처리
- `LocalDate.now()`를 사용해 서버 시간 기준으로 날짜 범위를 계산
- 용산 -> 광주송정, 광주송정 -> 용산 방향의 열차를 날짜별로 생성
- 사용자가 접속했을 때 항상 검색 가능한 기차가 보이도록 구성

### 면접에서 이렇게 설명하면 좋음

"외부 실시간 철도 데이터를 붙이지 않은 데모 환경에서도 실제 서비스처럼 보이게 하기 위해, 서버가 실행되는 시점 기준으로 앞으로 일정 기간의 열차 스케줄을 자동 생성하도록 구현했습니다."

### 핵심 코드 포인트

- 현재 날짜 계산: `LocalDate today = LocalDate.now();`
- 생성 범위 계산: `LocalDate endDate = today.plusDays(90);`
- 날짜별 반복 생성: `for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1))`

---

### 2-2. 기차 검색 로직 연결

파일: [TrainService.java](/Users/parksungmin/Workspace/Teambuilding/Teambuilding/backend/demo/src/main/java/com/example/demo/train/TrainService.java:9)

이 파일은 사용자가 특정 날짜의 기차를 검색할 수 있도록 만든 서비스 계층입니다.

### 이 파일에서 한 일

- 사용자가 입력한 날짜를 하루 시작 시각과 끝 시각으로 변환
- 출발지, 도착지, 날짜 범위를 기준으로 기차를 검색
- DataInitializer에서 생성한 더미 기차 데이터를 실제 검색 흐름과 연결

### 설명 포인트

"데이터를 단순히 넣어두는 데서 끝나지 않고, 사용자가 실제로 날짜 기반 검색을 할 수 있게 서비스 계층과 연결했습니다."

---

### 2-3. Gemini API 키 연동

파일: [application.properties](/Users/parksungmin/Workspace/Teambuilding/Teambuilding/backend/demo/src/main/resources/application.properties:14)

이 파일에는 Gemini API 키 설정이 들어 있습니다.

### 이 파일에서 한 일

- `gemini.api.key` 설정 추가
- 환경변수 `GEMINI_API_KEY`로 주입 가능하도록 구성
- 애플리케이션에서 Gemini API를 사용할 수 있는 기반 설정 마련

### 설명 포인트

"Gemini API를 서비스 코드에서 바로 쓰지 않고, 설정 파일을 통해 주입되도록 해서 환경별 관리가 가능하게 구성했습니다."

주의할 점:
현재 기본값이 파일에 남아 있으므로, 면접에서는 "실서비스라면 기본 키는 제거하고 환경변수나 시크릿 매니저만 사용하겠다"고 함께 말하면 더 좋습니다.

---

### 2-4. Gemini 기반 챗봇 서비스 구현

파일: [GeminiService.java](/Users/parksungmin/Workspace/Teambuilding/Teambuilding/backend/demo/src/main/java/com/example/demo/chatbot/GeminiService.java:23)

이 파일이 챗봇 기능의 핵심입니다.

### 이 파일에서 한 일

- Gemini API와 통신하는 `WebClient` 구성
- 사용자의 메시지와 대화 이력을 Gemini에 전달
- 시스템 프롬프트를 설계해 "기차 예매 챗봇" 역할을 부여
- 단순 답변 생성이 아니라, 필요한 경우 검색/예매/조회/취소 도구를 호출하도록 설계
- 함수 호출 결과를 다시 Gemini에 전달해 자연스러운 응답을 생성

### 이 기능의 의미

이 구조 덕분에 챗봇이 단순 문답형이 아니라 실제 서비스를 조작하는 인터페이스 역할을 하게 됩니다.

즉, 사용자는 "내일 용산에서 광주 가는 기차 찾아줘"처럼 자연어로 말하고, 챗봇은 내부적으로 검색 로직을 호출해 결과를 보여주게 됩니다.

### 면접용 설명

"저는 LLM이 임의로 답하지 않도록 하고, 실제 데이터와 연결된 기능만 수행하도록 함수 호출 기반 구조로 연결했습니다. 그래서 챗봇이 단순 텍스트 생성기가 아니라 예약 인터페이스로 동작합니다."

---

### 2-5. 챗봇 API 엔드포인트 구성

파일: [ChatbotController.java](/Users/parksungmin/Workspace/Teambuilding/Teambuilding/backend/demo/src/main/java/com/example/demo/chatbot/ChatbotController.java:14)

이 파일은 프론트엔드와 GeminiService 사이를 연결하는 컨트롤러입니다.

### 이 파일에서 한 일

- `/api/chatbot/chat` 엔드포인트로 사용자 메시지를 받음
- 로그인한 사용자 정보를 확인하고 `userId`를 챗봇 서비스에 전달
- `/history`로 이전 대화 조회
- `/clear`로 대화 이력 초기화

### 설명 포인트

"사용자별 챗봇 경험을 만들기 위해 인증 사용자 기준으로 대화 이력을 관리하도록 구성했습니다."

---

### 2-6. 챗봇 대화 이력 저장

파일:
- [ChatMessage.java](/Users/parksungmin/Workspace/Teambuilding/Teambuilding/backend/demo/src/main/java/com/example/demo/chatbot/ChatMessage.java:9)
- [ChatMessageRepository.java](/Users/parksungmin/Workspace/Teambuilding/Teambuilding/backend/demo/src/main/java/com/example/demo/chatbot/ChatMessageRepository.java:6)

### 이 파일에서 한 일

- 사용자별 챗봇 메시지를 DB에 저장하는 엔티티 설계
- 시간순 대화 조회 기능 구현
- 대화 초기화 기능 지원

### 설명 포인트

"대화 이력을 저장해서 사용자가 챗봇과 연속적인 대화를 할 수 있도록 만들었습니다. 이 덕분에 단발성 질의가 아니라 흐름 있는 예약 경험을 줄 수 있습니다."

---

### 2-7. Gemini가 호출하는 기능 도구 정의

파일:
- [MCPTool.java](/Users/parksungmin/Workspace/Teambuilding/Teambuilding/backend/demo/src/main/java/com/example/demo/chatbot/mcp/MCPTool.java:11)
- [MCPService.java](/Users/parksungmin/Workspace/Teambuilding/Teambuilding/backend/demo/src/main/java/com/example/demo/chatbot/mcp/MCPService.java:22)

### 이 파일에서 한 일

- Gemini가 사용할 수 있는 도구 목록 정의
- `search_trains`, `book_train`, `get_my_bookings`, `cancel_booking` 기능 연결
- Gemini 함수 호출을 실제 백엔드 서비스 메서드로 매핑

### 설명 포인트

"챗봇이 실제 기능을 수행하려면 LLM과 백엔드 서비스 사이의 연결 계층이 필요해서, 함수 호출 스펙과 실행 계층을 분리해 설계했습니다."

---

## 3. 결국 내가 한 일을 한 문장으로 요약하면

"저는 이 프로젝트에서 실제 예매 서비스처럼 보이도록 서버 시간 기준의 기차 데이터를 자동 생성했고, Gemini API를 연동해 사용자가 자연어로 검색과 예매를 진행할 수 있는 챗봇형 예약 인터페이스를 구현했습니다."

---

## 4. 면접용 발표 버전

### 30초 버전

"제 역할은 크게 두 가지였습니다. 먼저 데모 환경에서도 실제 예매 서비스처럼 보이도록 서버 시간 기준으로 기차 데이터를 자동 생성하는 기능을 구현했습니다. 그리고 Gemini API를 연동해서 사용자가 자연어로 기차를 검색하고 예매할 수 있도록 챗봇 기능을 만들었습니다. 이 챗봇은 단순 답변형이 아니라 실제 백엔드 검색/예매 로직을 호출하도록 설계한 것이 핵심입니다."

### 1분 버전

"제가 맡은 부분은 서비스의 현실감과 대화형 UX를 만드는 일이었습니다. 먼저 `DummyDataInitializer`를 통해 서버 실행 시점 기준으로 앞으로 일정 기간의 열차 데이터를 자동 생성해서, 사용자가 언제 접속해도 기차 검색 결과가 나오도록 했습니다. 그리고 Gemini API를 연동해 챗봇이 사용자의 자연어 요청을 이해하고, 내부적으로는 `search_trains`, `book_train` 같은 기능을 호출하도록 만들었습니다. 그래서 챗봇이 단순한 문답 도구가 아니라 실제 예약 흐름을 돕는 인터페이스로 동작하게 했습니다."

---

## 5. 예상 면접 질문과 답변

### Q1. 왜 DataInitializer가 필요했나요?

A. 실제 철도 데이터 API를 붙이지 않은 상태에서는 서비스가 비어 보일 수 있어서, 데모 환경에서도 항상 검색 가능한 기차가 있도록 초기 데이터를 자동 생성하기 위해 넣었습니다.

### Q2. 서버 시간 기준으로 생성했다는 게 무슨 의미인가요?

A. `LocalDate.now()`를 기준으로 날짜 범위를 계산해서 기차 데이터를 만들었기 때문에, 시간이 지나도 예매 가능한 데이터가 자연스럽게 유지됩니다.

### Q3. Gemini는 정확히 어떤 역할을 하나요?

A. 사용자의 자연어를 이해하고, 필요한 경우 검색/예매/조회/취소 같은 내부 기능을 호출하는 인터페이스 역할을 합니다. 즉, 챗봇 UI의 두뇌 역할입니다.

### Q4. 왜 그냥 챗봇 답변만 만들지 않고 함수 호출 구조를 썼나요?

A. LLM이 임의로 없는 기차 정보를 말하면 안 되기 때문입니다. 그래서 실제 데이터 처리는 백엔드 서비스가 하고, Gemini는 어떤 기능을 호출할지만 판단하도록 분리했습니다.

### Q5. 본인이 구현하면서 가장 중요하게 본 점은 무엇인가요?

A. 사용자가 봤을 때 "실제로 예약이 되는 서비스 같다"는 느낌을 주는 것이었습니다. 그래서 데이터 자동 생성과 자연어 기반 예약 흐름을 함께 신경 썼습니다.

### Q6. 아쉬운 점이나 개선점은 무엇인가요?

A. 현재는 좌석 수량, 중복 예매 방지, 더 정교한 날짜 해석, API 키 보안 같은 부분을 더 보완할 수 있습니다. 실서비스 수준으로 가려면 이 부분이 추가되어야 합니다.

---

## 6. 면접에서 강조하면 좋은 포인트

- 단순 CRUD가 아니라 "서비스처럼 보이게 만드는 역할"을 했다는 점
- 서버 시간 기준 데이터 생성으로 데모 품질을 높였다는 점
- Gemini를 단순 답변형이 아니라 실제 기능 호출형 챗봇으로 연결했다는 점
- 사용자별 대화 이력 저장까지 고려해 연속적인 UX를 만들었다는 점

---

## 7. 최종 정리

제 기여는 단순히 코드 몇 줄을 추가한 것이 아니라, 프로젝트가 실제 예매 서비스처럼 보이도록 만드는 핵심 경험을 만든 작업이라고 정리할 수 있습니다.

정리하면 다음과 같습니다.

- 서버 시간 기반 기차 데이터 자동 생성
- 날짜 기반 기차 검색 흐름 연결
- Gemini API 연동
- 챗봇 프롬프트 및 함수 호출 구조 설계
- 사용자별 대화 이력 저장 및 관리
- 챗봇을 통한 검색/예매/조회/취소 흐름 연결

즉, "현실감 있는 데이터 + 자연어 인터페이스"를 담당한 역할이라고 설명하는 것이 가장 적절합니다.
