package com.example.demo.booking;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface BookingRepository extends JpaRepository<Booking, Long> {
    List<Booking> findAllByUser_Id(Long userId);

    @Query("SELECT b FROM Booking b JOIN FETCH b.user JOIN FETCH b.train WHERE b.user.id = :userId")
    List<Booking> findAllByUserIdWithDetails(@Param("userId") Long userId);

    boolean existsByUser_IdAndTrain_IdAndStatus(Long userId, Long trainId, BookingStatus status);

    boolean existsByUser_IdAndTrain_IdAndStatusIn(Long userId, Long trainId, List<BookingStatus> statuses);
}
