package ru.vsu.ingress.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface RequestLogRepository extends JpaRepository<RequestLog, String> {

    @Modifying
    @Transactional
    @Query("""
            update RequestLog r
               set r.mirrorStatus = :status,
                   r.mirrorResponse = :response,
                   r.matchResult = :match,
                   r.mirrorError = :error
             where r.id = :id
            """)
    int updateMirrorResult(@Param("id") String id,
                           @Param("status") Integer status,
                           @Param("response") String response,
                           @Param("match") Boolean match,
                           @Param("error") String error);
}
