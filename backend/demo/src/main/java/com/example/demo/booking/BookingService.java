package com.example.demo.booking;

import com.example.demo.booking.dto.BookingResponseDto;
import com.example.demo.train.Train;
import com.example.demo.train.TrainRepository;
import com.example.demo.user.User;
import com.example.demo.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BookingService {

    private final BookingRepository bookingRepository;
    private final UserRepository userRepository;
    private final TrainRepository trainRepository;

    @Transactional
    public BookingResponseDto bookTrain(Long userId, Long trainId) {
        if (userId == null || trainId == null) {
            throw new IllegalArgumentException("사용자 정보와 기차 정보가 필요합니다.");
        }

        User user = userRepository.findById(userId).orElseThrow(() -> new IllegalArgumentException("존재하지 않는 회원입니다."));
        Train train = trainRepository.findById(trainId).orElseThrow(() -> new IllegalArgumentException("존재하지 않는 기차입니다."));

        if (!train.getDepartureTime().isAfter(LocalDateTime.now())) {
            throw new IllegalArgumentException("이미 출발한 기차는 예매할 수 없습니다.");
        }

        boolean alreadyBooked = bookingRepository.existsByUser_IdAndTrain_IdAndStatusIn(
                userId, trainId, List.of(BookingStatus.PENDING, BookingStatus.CONFIRMED));
        if (alreadyBooked) {
            throw new IllegalArgumentException("이미 예매한 기차입니다.");
        }

        Booking newBooking = new Booking(user, train);
        Booking savedBooking = bookingRepository.save(newBooking);
        return new BookingResponseDto(savedBooking);
    }

    @Transactional(readOnly = true)
    public List<BookingResponseDto> findBookingsByUserId(Long userId) {
        List<Booking> bookings = bookingRepository.findAllByUserIdWithDetails(userId);
        return bookings.stream()
                .map(BookingResponseDto::new)
                .collect(Collectors.toList());
    }

    @Transactional
    public BookingResponseDto confirmBooking(Long bookingId, Long userId) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 예매입니다."));

        if (!booking.getUser().getId().equals(userId)) {
            throw new IllegalArgumentException("예매 확인 권한이 없습니다.");
        }

        if (booking.getStatus() != BookingStatus.PENDING) {
            throw new IllegalStateException("이미 처리된 예매입니다.");
        }

        booking.setStatus(BookingStatus.CONFIRMED);
        Booking savedBooking = bookingRepository.save(booking);
        return new BookingResponseDto(savedBooking);
    }

    @Transactional
    public void cancelBooking(Long bookingId, Long userId) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 예매입니다."));

        if (!booking.getUser().getId().equals(userId)) {
            throw new IllegalArgumentException("예매 취소 권한이 없습니다.");
        }

        if (booking.getStatus() == BookingStatus.CANCELED) {
            throw new IllegalArgumentException("이미 취소된 예매입니다.");
        }

        booking.setStatus(BookingStatus.CANCELED);
        bookingRepository.save(booking);
    }
}
