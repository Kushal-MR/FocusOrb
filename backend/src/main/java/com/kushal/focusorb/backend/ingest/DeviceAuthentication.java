package com.kushal.focusorb.backend.ingest;

import com.kushal.focusorb.backend.device.DeviceCredentials;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class DeviceAuthentication implements HandlerInterceptor, WebMvcConfigurer {
    static final String DEVICE_ID = "focusorb.deviceId";
    private final DeviceCredentials credentials;

    DeviceAuthentication(DeviceCredentials credentials) {
        this.credentials = credentials;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Everything under /api needs a token, so a new endpoint is protected by default.
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        var values = request.getHeaders("Authorization");
        String auth = values.hasMoreElements() ? values.nextElement() : "";
        if (!values.hasMoreElements() && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            var device = credentials.authenticate(auth.substring(7));
            if (device.isPresent()) {
                checkScope(request, device.get().scope());
                request.setAttribute(DEVICE_ID, device.get().id());
                return true;
            }
        }
        response.setHeader("WWW-Authenticate", "Bearer");
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "A valid device bearer token is required");
    }

    /** GET and HEAD only read. Every other method may change data, so it needs the upload right.
     * A new endpoint therefore gets the stricter rule unless it is a plain read. */
    private static void checkScope(HttpServletRequest request, DeviceCredentials.Scope scope) {
        String method = request.getMethod();
        boolean reading = HttpMethod.GET.matches(method) || HttpMethod.HEAD.matches(method);
        if (reading && !scope.allowsReading()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This device token can upload but not read");
        }
        if (!reading && !scope.allowsUploading()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This device token can read but not upload");
        }
    }
}
