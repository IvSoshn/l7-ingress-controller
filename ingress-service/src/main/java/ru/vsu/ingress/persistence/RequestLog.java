package ru.vsu.ingress.persistence;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "request_log")
public class RequestLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String path;
    private String body;
    private LocalDateTime timestamp;
    private boolean mirrored;

    @Column(columnDefinition = "TEXT")
    private String prodResponse; // Ответ от основного бэкенда

    private Boolean isMatch; // Совпали ли ответы (null, если не зеркалировали)

    public RequestLog() {}

    public RequestLog(String path, String body, boolean mirrored) {
        this.path = path;
        this.body = body;
        this.timestamp = LocalDateTime.now();
        this.mirrored = mirrored;
    }

    // Геттеры и сеттеры
    public Long getId() { return id; }
    public String getPath() { return path; }
    public String getBody() { return body; }
    public LocalDateTime getTimestamp() { return timestamp; }
    public boolean isMirrored() { return mirrored; }
    public String getProdResponse() { return prodResponse; }
    public void setProdResponse(String prodResponse) { this.prodResponse = prodResponse; }
    public Boolean getIsMatch() { return isMatch; }
    public void setIsMatch(Boolean isMatch) { this.isMatch = isMatch; }
}