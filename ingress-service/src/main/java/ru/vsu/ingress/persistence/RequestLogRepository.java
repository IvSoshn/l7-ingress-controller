package ru.vsu.ingress.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RequestLogRepository extends JpaRepository<RequestLog, Long> {
    long countByMirrored(boolean mirrored); // Пригодится для статистики
}