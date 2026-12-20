package com.kushal.focusorb.backend.sleep;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class NightsController {
    private final NightReads nights;

    NightsController(NightReads nights) {
        this.nights = nights;
    }

    @GetMapping("/api/v1/nights")
    ResponseEntity<List<NightReads.Entry>> nights(@RequestParam(name = "days", required = false) String days,
                                                 @RequestParam(name = "to", required = false) String to) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(nights.read(parseDays(days), parseDate(to)));
    }

    private static int parseDays(String value) {
        if (value == null) return 14;
        try {
            int days = Integer.parseInt(value);
            if (days >= 1 && days <= 90) return days;
        } catch (NumberFormatException ignored) {
            // Out-of-range values and non-integers share the same parameter error.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "days must be an integer from 1 to 90");
    }

    private static LocalDate parseDate(String value) {
        if (value == null) return null;
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() >= 1 && date.getYear() <= 9999) return date;
        } catch (DateTimeParseException ignored) {
            // Report the expected format without echoing the supplied value.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "to must be a date in YYYY-MM-DD format");
    }
}
