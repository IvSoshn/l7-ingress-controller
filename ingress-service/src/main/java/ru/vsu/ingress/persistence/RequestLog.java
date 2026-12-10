package ru.vsu.ingress.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * One proxied request. The primary key is a UUID generated before the request is forwarded,
 * so mirroring can update the row without waiting for a database-generated id.
 */
@Entity
@Table(name = "request_log")
public class RequestLog {
    @Id
    @Column(length = 36)
    private String id;

    @Column(length = 128)
    private String routeId;

    @Column(length = 16)
    private String method;

    @Column(length = 2048)
    private String path;

    @Column(length = 2048)
    private String query;

    @Column(columnDefinition = "TEXT")
    private String requestBody;

    private int prodStatus;

    @Column(columnDefinition = "TEXT")
    private String prodResponse;

    private boolean mirrored;

    private Integer mirrorStatus;

    @Column(columnDefinition = "TEXT")
    private String mirrorResponse;

    private Boolean matchResult;

    @Column(length = 512)
    private String mirrorError;

    private long durationMs;

    private Instant createdAt;

    public RequestLog() {
    }

    public RequestLog(String id, String routeId, String method, String path, String query,
                      String requestBody, Instant createdAt) {
        this.id = id;
        this.routeId = routeId;
        this.method = method;
        this.path = path;
        this.query = query;
        this.requestBody = requestBody;
        this.createdAt = createdAt;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getRouteId() { return routeId; }
    public void setRouteId(String routeId) { this.routeId = routeId; }
    public String getMethod() { return method; }
    public void setMethod(String method) { this.method = method; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }
    public String getRequestBody() { return requestBody; }
    public void setRequestBody(String requestBody) { this.requestBody = requestBody; }
    public int getProdStatus() { return prodStatus; }
    public void setProdStatus(int prodStatus) { this.prodStatus = prodStatus; }
    public String getProdResponse() { return prodResponse; }
    public void setProdResponse(String prodResponse) { this.prodResponse = prodResponse; }
    public boolean isMirrored() { return mirrored; }
    public void setMirrored(boolean mirrored) { this.mirrored = mirrored; }
    public Integer getMirrorStatus() { return mirrorStatus; }
    public void setMirrorStatus(Integer mirrorStatus) { this.mirrorStatus = mirrorStatus; }
    public String getMirrorResponse() { return mirrorResponse; }
    public void setMirrorResponse(String mirrorResponse) { this.mirrorResponse = mirrorResponse; }
    public Boolean getMatchResult() { return matchResult; }
    public void setMatchResult(Boolean matchResult) { this.matchResult = matchResult; }
    public String getMirrorError() { return mirrorError; }
    public void setMirrorError(String mirrorError) { this.mirrorError = mirrorError; }
    public long getDurationMs() { return durationMs; }
    public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
