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

    public RequestLog() {}

    public RequestLog(String path, String body, boolean mirrored) {
        this.path = path;
        this.body = body;
        this.timestamp = LocalDateTime.now();
        this.mirrored = mirrored;
    }

    // Геттеры и сеттеры (можно сгенерировать Alt+Insert в IDEA)
    public Long getId() { return id; }
    public String getPath() { return path; }
    public String getBody() { return body; }
    public LocalDateTime getTimestamp() { return timestamp; }
    public boolean isMirrored() { return mirrored; }
}