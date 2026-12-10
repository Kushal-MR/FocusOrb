package com.kushal.focusorb.backend.ingest;

import com.kushal.focusorb.backend.device.DeviceCredentials;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.*;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.exc.InvalidTypeIdException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

@RestController
class BatchController {
    private final int maxBodyBytes;
    private final Validator validator;
    private final BatchWriter writer;
    private final JsonMapper json = JsonMapper.builder()
            .addModule(new SimpleModule().addDeserializer(Instant.class, new UtcInstantReader()))
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    BatchController(Validator validator, BatchWriter writer,
                    @Value("${focusorb.ingest.max-body-bytes}") int maxBodyBytes) {
        if (maxBodyBytes < 1) throw new IllegalArgumentException("max-body-bytes must be positive");
        this.maxBodyBytes = maxBodyBytes;
        this.validator = validator;
        this.writer = writer;
    }

    @PostMapping(path = "/api/v1/batches", consumes = MediaType.APPLICATION_JSON_VALUE)
    BatchWriter.Result ingest(@RequestAttribute(DeviceAuthentication.DEVICE_ID) long deviceId,
                              HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > maxBodyBytes) throw tooLarge();
        var stream = request.getInputStream();
        byte[] body = stream.readNBytes(maxBodyBytes);
        if (body.length == maxBodyBytes && stream.read() != -1) throw tooLarge();
        // Parsing and re-serializing would erase differences in whitespace and field order.
        Batch batch;
        try {
            batch = json.readValue(body, Batch.class);
        } catch (JacksonException e) {
            var path = new StringBuilder();
            for (var part : e.getPath()) {
                if (part.getPropertyName() != null) {
                    if (!path.isEmpty()) path.append('.');
                    path.append(part.getPropertyName());
                } else if (part.getIndex() >= 0) {
                    path.append('[').append(part.getIndex()).append(']');
                }
            }
            if (e instanceof InvalidTypeIdException) path.append(".type");
            throw badRequest(path.isEmpty() ? "Invalid batch JSON" : "Invalid value at " + path);
        }
        if (batch == null) throw badRequest("Expected a batch object");
        checkSampleCounts(batch);
        var errors = validator.validate(batch);
        if (!errors.isEmpty()) {
            var error = errors.iterator().next();
            throw badRequest(error.getPropertyPath() + " " + error.getMessage());
        }
        return writer.apply(deviceId, DeviceCredentials.sha256(body), batch);
    }

    private static void checkSampleCounts(Batch batch) {
        if (batch.items() == null) return;
        int total = 0;
        for (int i = 0; i < batch.items().size(); i++) {
            if (batch.items().get(i) instanceof Batch.HeartRate hr && hr.samples() != null) {
                int size = hr.samples().size();
                if (size > 10_000) throw badRequest("items[" + i + "].samples exceeds 10000 samples");
                total += size;
                if (total > 50_000) throw badRequest("Batch exceeds 50000 heart rate samples");
            }
        }
    }

    private ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "Body exceeds " + maxBodyBytes + " bytes");
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }

    private static class UtcInstantReader extends ValueDeserializer<Instant> {
        @Override
        public Instant deserialize(JsonParser p, DeserializationContext context) {
            if (p.hasToken(JsonToken.VALUE_STRING)) {
                String text = p.getString();
                try {
                    var time = java.time.OffsetDateTime.parse(text);
                    // V1 stores microseconds. Rounding a version or a sample key silently
                    // could turn two different observations into one.
                    if (time.getOffset().getTotalSeconds() == 0 && time.getNano() % 1000 == 0
                            && time.getYear() >= 1 && time.getYear() <= 9999) {
                        return time.toInstant();
                    }
                } catch (DateTimeParseException ignored) {
                    // Report the same wire format error for every invalid timestamp.
                }
            }
            throw context.weirdStringException(p.getValueAsString(), Instant.class,
                    "Expected an ISO-8601 UTC timestamp with microsecond precision");
        }
    }
}
