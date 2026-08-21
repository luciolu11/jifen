package com.lys.points.activity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ActivityRepository extends JpaRepository<Activity, Long> {

    Optional<Activity> findByCode(String code);

    boolean existsByCode(String code);

    List<Activity> findByActiveTrueOrderByIdAsc();
}
