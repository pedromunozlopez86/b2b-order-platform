package com.b2b.orders.processor.infrastructure.http;

import com.b2b.orders.processor.application.error.ExternalDependencyException;
import java.io.IOException;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

/** Tabla de clasificación de errores HTTP (Anexo A de la propuesta). */
final class HttpResponses {

    private HttpResponses() {
    }

    /** 429, 5xx → transitorio (408 también); cualquier otro estado inesperado → definitivo. */
    static HttpCallException classify(String dependency, ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        String message = dependency + " responded " + status;
        if (status == 429) {
            return new HttpCallException(ExternalDependencyException.Kind.TRANSIENT,
                    message, parseRetryAfter(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)), null);
        }
        if (status >= 500 || status == 408) {
            return HttpCallException.transientFailure(message, null);
        }
        return HttpCallException.permanentFailure(message, null);
    }

    /** Ejecuta un intento y traduce las excepciones de transporte y de parseo a la clasificación común. */
    static <T> T attempt(String dependency, Supplier<T> call) {
        try {
            return call.get();
        } catch (HttpCallException e) {
            throw e;
        } catch (ResourceAccessException e) {
            // Conexión rechazada, timeout de conexión o de lectura.
            throw HttpCallException.transientFailure(dependency + " unreachable: " + rootMessage(e), e);
        } catch (RestClientException e) {
            throw HttpCallException.permanentFailure(dependency + " returned an unreadable body: " + rootMessage(e), e);
        }
    }

    /** Tolerant reader: se ignoran campos desconocidos, pero un campo obligatorio ausente o un enum desconocido es definitivo. */
    static <E extends Enum<E>> E requiredEnum(String dependency, String field, String raw, Class<E> type) {
        if (raw == null) {
            throw HttpCallException.permanentFailure(dependency + " body is missing " + field, null);
        }
        try {
            return Enum.valueOf(type, raw);
        } catch (IllegalArgumentException e) {
            throw HttpCallException.permanentFailure(dependency + " body has unknown " + field + " '" + raw + "'", e);
        }
    }

    static String requiredText(String dependency, String field, String raw) {
        if (raw == null || raw.isBlank()) {
            throw HttpCallException.permanentFailure(dependency + " body is missing " + field, null);
        }
        return raw;
    }

    static Duration parseRetryAfter(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Duration.ofSeconds(Math.max(0, Long.parseLong(value.trim())));
        } catch (NumberFormatException ignored) {
            try {
                Duration d = Duration.between(ZonedDateTime.now(),
                        ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME));
                return d.isNegative() ? Duration.ZERO : d;
            } catch (DateTimeParseException e) {
                return null;
            }
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName() + (root.getMessage() != null ? ": " + root.getMessage() : "");
    }
}
