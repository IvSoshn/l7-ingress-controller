package ru.vsu.ingress.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface RequestLogRepository extends JpaRepository<RequestLog, Long> {
    long countByMirrored(boolean mirrored);

    @Modifying
    @Transactional
    @Query("UPDATE RequestLog r SET r.isMatch = :isMatch WHERE r.id = :id")
    void updateIsMatch(@Param("id") Long id, @Param("isMatch") Boolean isMatch);
}