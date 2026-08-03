package com.example.demo.train;

import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface TrainRepository extends JpaRepository<Train, Long> {
    // 출발지, 도착지, 특정 날짜(해당일 00:00 ~ 23:59)로 기차 목록 검색
    List<Train> findAllByOriginAndDestinationAndDepartureTimeBetween(
            String origin, String destination, LocalDateTime startOfDay, LocalDateTime endOfDay);

    // 더미 데이터가 이미 필요한 날짜 범위까지 커버하는지 확인하기 위한 최신 출발 시간 조회
    Optional<Train> findTopByOrderByDepartureTimeDesc();
}
