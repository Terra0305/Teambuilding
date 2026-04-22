package com.example.demo.booking;

import com.example.demo.train.Train;
import com.example.demo.train.TrainRepository;
import com.example.demo.user.User;
import com.example.demo.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("h2")
@Transactional
class BookingServiceTests {

    @Autowired
    private BookingService bookingService;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TrainRepository trainRepository;

    @Test
    void booksFutureTrainSuccessfully() {
        User user = userRepository.save(new User("booking-user-1", "encoded-password", "User One"));
        Train train = trainRepository.save(new Train(
                "KTX_TEST_FUTURE_1",
                "용산",
                "광주송정",
                LocalDateTime.now().plusDays(1),
                LocalDateTime.now().plusDays(1).plusHours(2),
                50000
        ));

        var response = bookingService.bookTrain(user.getId(), train.getId());

        assertNotNull(response);
        assertEquals("KTX_TEST_FUTURE_1", response.getTrainNumber());
        assertEquals(1, bookingRepository.findAllByUser_Id(user.getId()).size());
    }

    @Test
    void preventsDuplicateConfirmedBooking() {
        User user = userRepository.save(new User("booking-user-2", "encoded-password", "User Two"));
        Train train = trainRepository.save(new Train(
                "KTX_TEST_FUTURE_2",
                "용산",
                "광주송정",
                LocalDateTime.now().plusDays(1),
                LocalDateTime.now().plusDays(1).plusHours(2),
                50000
        ));

        bookingService.bookTrain(user.getId(), train.getId());

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> bookingService.bookTrain(user.getId(), train.getId())
        );

        assertEquals("이미 예매한 기차입니다.", exception.getMessage());
    }

    @Test
    void preventsBookingPastTrain() {
        User user = userRepository.save(new User("booking-user-3", "encoded-password", "User Three"));
        Train train = trainRepository.save(new Train(
                "KTX_TEST_PAST_1",
                "용산",
                "광주송정",
                LocalDateTime.now().minusHours(2),
                LocalDateTime.now().minusMinutes(30),
                50000
        ));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> bookingService.bookTrain(user.getId(), train.getId())
        );

        assertEquals("이미 출발한 기차는 예매할 수 없습니다.", exception.getMessage());
    }

    @Test
    void preventsDoubleCancel() {
        User user = userRepository.save(new User("booking-user-4", "encoded-password", "User Four"));
        Train train = trainRepository.save(new Train(
                "KTX_TEST_FUTURE_3",
                "용산",
                "광주송정",
                LocalDateTime.now().plusDays(2),
                LocalDateTime.now().plusDays(2).plusHours(2),
                50000
        ));

        Long bookingId = bookingService.bookTrain(user.getId(), train.getId()).getBookingId();
        bookingService.cancelBooking(bookingId, user.getId());

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> bookingService.cancelBooking(bookingId, user.getId())
        );

        assertEquals("이미 취소된 예매입니다.", exception.getMessage());
    }
}
