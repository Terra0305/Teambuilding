package com.example.demo.chatbot.mcp;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class MCPTool {
    private String name;
    private String description;
    private Map<String, Object> parameters;
    
    public static MCPTool searchTrains() {
        return new MCPTool(
            "search_trains",
            "특정 날짜의 출발지에서 도착지로 가는 기차를 검색합니다",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "origin", Map.of(
                        "type", "string",
                        "description", "출발지 (예: 용산, 서울, 부산)"
                    ),
                    "destination", Map.of(
                        "type", "string",
                        "description", "도착지 (예: 광주송정, 대전, 동대구)"
                    ),
                    "date", Map.of(
                        "type", "string",
                        "description", "날짜 (YYYY-MM-DD 형식, 예: 2025-08-03)"
                    )
                ),
                "required", new String[]{"origin", "destination", "date"}
            )
        );
    }
    
    public static MCPTool bookTrain() {
        // userId는 스키마에 노출하지 않는다: GeminiService.handleFunctionCall이
        // JWT로 인증된 실제 로그인 사용자의 ID로 항상 덮어쓰기 때문에, 모델이 알 수도
        // 없는 값을 "필수 파라미터"로 요구하면 모델이 사용자에게 되묻거나 값을
        // 지어내는(hallucination) 원인이 된다.
        return new MCPTool(
            "book_train",
            "선택한 기차를 예매합니다. 사용자가 로그인되어 있어야 합니다",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "trainId", Map.of(
                        "type", "integer",
                        "description", "예매할 기차의 ID"
                    )
                ),
                "required", new String[]{"trainId"}
            )
        );
    }

    public static MCPTool getMyBookings() {
        return new MCPTool(
            "get_my_bookings",
            "현재 사용자의 예매 목록을 조회합니다",
            Map.of(
                "type", "object",
                "properties", Map.of(),
                "required", new String[]{}
            )
        );
    }

    public static MCPTool cancelBooking() {
        return new MCPTool(
            "cancel_booking",
            "예매를 취소합니다",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "bookingId", Map.of(
                        "type", "integer",
                        "description", "취소할 예매의 ID"
                    )
                ),
                "required", new String[]{"bookingId"}
            )
        );
    }
}
