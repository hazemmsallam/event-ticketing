package com.eventticketing.web.admin;

import com.eventticketing.reservation.dto.BookingResponse;
import com.eventticketing.reservation.dto.PaymentResponse;
import com.eventticketing.web.mobile.BookingController;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.*;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.time.Instant;
import java.util.*;

/** Bounded, process-local operational history. Never retain request bodies, tokens or error text. */
@ControllerAdvice(assignableTypes = BookingController.class)
public class BookingActivity implements WebMvcConfigurer, HandlerInterceptor, ResponseBodyAdvice<Object> {
    public record Entry(Instant at, String operation, String outcome, Long bookingId, Long eventId,
                        Integer quantity, String status, Integer httpStatus, String problem) {}

    private static final String KEY = BookingActivity.class.getName();
    private final LinkedHashMap<Object, Entry> recent = new LinkedHashMap<>();

    synchronized List<Entry> snapshot() {
        return List.copyOf(recent.reversed().values());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/bookings", "/api/bookings/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method) || method.getBeanType() != BookingController.class) return true;
        String action = switch (method.getMethod().getName()) {
            case "create" -> "CREATE";
            case "changeItems" -> "CHANGE_ITEMS";
            case "changeSeats" -> "CHANGE_SEATS";
            case "pay" -> "PAY";
            case "cancel" -> "CANCEL";
            default -> null;
        };
        if (action == null) return true;
        Long id = null;
        if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> vars
                && vars.get("id") instanceof String raw) {
            try { id = Long.valueOf(raw); } catch (NumberFormatException ignored) { /* MVC validates */ }
        }
        Object token = new Object();
        request.setAttribute(KEY, token);
        synchronized (this) {
            if (recent.size() >= 250) recent.pollFirstEntry();
            recent.put(token, new Entry(Instant.now(), action, "IN_PROGRESS", id, null, null, null, null, null));
        }
        return true;
    }

    @Override
    public boolean supports(MethodParameter parameter, Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter parameter, MediaType type,
                                  Class<? extends HttpMessageConverter<?>> converter,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (request instanceof ServletServerHttpRequest servlet) {
            var req = servlet.getServletRequest();
            if (req.getAttribute(KEY) != null && (body instanceof BookingResponse || body instanceof PaymentResponse)) {
                req.setAttribute(KEY + ".result", body);
            }
        }
        return body;
    }

    @Override
    public synchronized void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                             Object handler, Exception error) {
        Object token = request.getAttribute(KEY);
        Entry e = recent.get(token);
        if (e == null) return;
        Object result = request.getAttribute(KEY + ".result");
        Long id = e.bookingId(), event = null;
        Integer quantity = null;
        String status = null;
        int code = error == null ? response.getStatus() : 500;
        String problem = switch (code) {
            case 400 -> "Invalid request";
            case 401, 403 -> "Access denied";
            case 404 -> "Booking or event not found";
            case 409 -> "Inventory, active hold or payment conflict";
            case 422 -> "Booking rule rejected the request";
            default -> code >= 400 ? "Request failed" : null;
        };
        if (result instanceof BookingResponse b) {
            id = b.id();
            event = b.eventId();
            quantity = b.quantity();
            status = b.status().name();
        } else if (result instanceof PaymentResponse p) {
            status = p.status() == null ? null : p.status().name();
            if (!p.success()) problem = "Payment not confirmed";
        }
        recent.put(token, new Entry(e.at(), e.operation(), problem == null ? "SUCCESS" : "FAILED",
                id, event, quantity, status, code, problem));
    }
}
