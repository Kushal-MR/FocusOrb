package com.kushal.focusorb.backend.ingest;

import com.kushal.focusorb.backend.device.DeviceCredentials;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.concurrent.Semaphore;
import org.hibernate.validator.HibernateValidatorFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.StreamReadConstraints;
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
    // One upload at work, two waiting. More would take the threads that serve reads and health.
    private final Semaphore uploads = new Semaphore(3);
    // A full 2 MiB batch of heart-rate samples has about 270,000 tokens. Two bytes of JSON like
    // [] can cost 100 bytes of memory, so without this limit one request could fill the heap.
    private static final int MAX_TOKENS = 400_000;
    private final JsonMapper json = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder().maxTokenCount(MAX_TOKENS).build()).build())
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

    BatchController(ValidatorFactory factory, BatchWriter writer,
                    @Value("${focusorb.ingest.max-body-bytes}") int maxBodyBytes) {
        if (maxBodyBytes < 1) throw new IllegalArgumentException("max-body-bytes must be positive");
        this.maxBodyBytes = maxBodyBytes;
        // Only one indexed error reaches the phone, even if thousands of samples are invalid.
        this.validator = factory.unwrap(HibernateValidatorFactory.class).usingContext().failFast(true).getValidator();
        this.writer = writer;
    }

    @PostMapping(path = "/api/v1/batches", consumes = MediaType.APPLICATION_JSON_VALUE)
    BatchWriter.Result ingest(@RequestAttribute(DeviceAuthentication.DEVICE_ID) long deviceId,
                              HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > maxBodyBytes) throw tooLarge();
        if (!uploads.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Other uploads are still being saved");
        }
        try {
            return readAndApply(deviceId, request);
        } finally {
            uploads.release();
        }
    }

    private BatchWriter.Result readAndApply(long deviceId, HttpServletRequest request) throws IOException {
        var stream = request.getInputStream();
        byte[] body = stream.readNBytes(maxBodyBytes);
        if (body.length == maxBodyBytes && stream.read() != -1) throw tooLarge();
        // One batch at a time: the database lock serializes writes anyway, and parsed JSON can
        // take many times the size of its body. Several at once could fill the small heap.
        // The body is read before this, so a slow connection cannot hold up the others.
        synchronized (this) {
            return parseAndApply(deviceId, body);
        }
    }

    private BatchWriter.Result parseAndApply(long deviceId, byte[] body) {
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
        // Hash the exact bytes: re-serializing would erase differences in whitespace and field order.
        try {
            return writer.apply(deviceId, DeviceCredentials.sha256(body), batch);
        } catch (DataAccessException failure) {
            // PostgreSQL reports lock timeouts as lock_not_available.
            if (failure.getMostSpecificCause() instanceof SQLException sql && "55P03".equals(sql.getSQLState())) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Database is busy");
            }
            throw failure;
        }
    }

    private static void checkSampleCounts(Batch batch) {
        if (batch.items() == null) return;
        if (batch.items().size() > 1000) throw badRequest("items size must be between 1 and 1000");
        int total = 0;
        int invalidCounts = 0;
        for (int i = 0; i < batch.items().size(); i++) {
            if (batch.items().get(i) instanceof Batch.Focus focus) {
                if (focus.distractionsPerApp().size() > 500) {
                    throw badRequest("items[" + i + "].distractionsPerApp exceeds 500 apps");
                }
                for (var entry : focus.distractionsPerApp().entrySet()) {
                    if (entry.getValue() == null || entry.getValue() < 0 || entry.getKey().indexOf('\0') >= 0) invalidCounts++;
                }
                if (invalidCounts > 100) throw badRequest("Too many invalid distractionsPerApp values");
            }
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
        // Every time in a batch describes something that already happened. A time further
        // ahead than this comes from a wrong clock or a forged request. Stored as a record's
        // hcLastModified, it would make every later, correct version look older and be ignored.
        private static final Duration CLOCK_SLACK = Duration.ofDays(1);

        @Override
        public Instant deserialize(JsonParser p, DeserializationContext context) {
            if (p.hasToken(JsonToken.VALUE_STRING)) {
                String text = p.getString();
                try {
                    var time = java.time.OffsetDateTime.parse(text);
                    // V1 stores microseconds. Rounding a version or a sample key silently
                    // could turn two different observations into one.
                    if (time.getOffset().getTotalSeconds() == 0 && time.getNano() % 1000 == 0
                            && time.getYear() >= 1 && time.getYear() <= 9999
                            && !time.toInstant().isAfter(Instant.now().plus(CLOCK_SLACK))) {
                        return time.toInstant();
                    }
                } catch (DateTimeParseException ignored) {
                    // Report the same wire format error for every invalid timestamp.
                }
            }
            throw context.weirdStringException(p.getValueAsString(), Instant.class,
                    "Expected an ISO-8601 UTC timestamp with microsecond precision, at most a day ahead");
        }
    }
}
