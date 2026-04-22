package com.example.demo.booking;

import com.example.demo.booking.dto.BookingRequestDto;
import com.example.demo.booking.dto.BookingResponseDto;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import com.example.demo.security.UserDetailsImpl;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class BookingController {

    private final BookingService bookingService;

    @PostMapping("/api/bookings")
    public ResponseEntity<BookingResponseDto> createBooking(
            @RequestBody BookingRequestDto requestDto,
            @AuthenticationPrincipal UserDetailsImpl userDetails) {
        if (userDetails == null) {
            return ResponseEntity.status(401).build();
        }
        Long userId = userDetails.getUser().getId();
        BookingResponseDto booking = bookingService.bookTrain(userId, requestDto.getTrainId());
        return ResponseEntity.ok(booking);
    }

    @GetMapping("/api/my-bookings")
    public ResponseEntity<?> getMyBookings(@AuthenticationPrincipal UserDetailsImpl userDetails) {
        if (userDetails == null) {
            return ResponseEntity.status(401).body(Map.of("message", "로그인이 필요합니다."));
        }
        Long userId = userDetails.getUser().getId();
        return ResponseEntity.ok(bookingService.findBookingsByUserId(userId));
    }

    @DeleteMapping("/api/bookings/{bookingId}")
    public ResponseEntity<String> cancelBooking(@PathVariable Long bookingId, @AuthenticationPrincipal UserDetailsImpl userDetails) {
        if (userDetails == null) {
            return ResponseEntity.status(401).body("로그인이 필요합니다.");
        }
        Long userId = userDetails.getUser().getId();
        bookingService.cancelBooking(bookingId, userId);
        return ResponseEntity.ok("예매가 성공적으로 취소되었습니다.");
    }
}
