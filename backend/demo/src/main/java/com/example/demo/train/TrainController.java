package com.example.demo.train;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequiredArgsConstructor
public class TrainController {

    private final TrainService trainService;

    @GetMapping("/api/trains")
    public ResponseEntity<?> getTrains(@RequestParam String origin,
                                       @RequestParam String destination,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        try {
            if (origin == null || origin.isBlank() || destination == null || destination.isBlank()) {
                return ResponseEntity.badRequest().body("출발지와 도착지는 필수입니다.");
            }

            List<Train> searchResult = trainService.searchTrains(origin.trim(), destination.trim(), date);
            return ResponseEntity.ok(searchResult);
        } catch (Exception e) {
            return ResponseEntity.status(500).body("서버 오류: " + e.getMessage());
        }
    }
}
