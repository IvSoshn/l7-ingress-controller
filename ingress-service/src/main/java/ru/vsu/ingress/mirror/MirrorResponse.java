package ru.vsu.ingress.mirror;

import org.springframework.http.HttpStatusCode;

record MirrorResponse(int status, byte[] body) {
    static MirrorResponse of(HttpStatusCode status, byte[] body) {
        return new MirrorResponse(status.value(), body == null ? new byte[0] : body);
    }
}
