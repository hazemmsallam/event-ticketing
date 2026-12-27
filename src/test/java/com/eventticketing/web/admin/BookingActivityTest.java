package com.eventticketing.web.admin;

import com.eventticketing.common.security.CustomerId;
import com.eventticketing.reservation.domain.BookingStatus;
import com.eventticketing.reservation.dto.PaymentResponse;
import com.eventticketing.web.mobile.BookingController;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class BookingActivityTest {
    private final BookingActivity activity = new BookingActivity();
    private final BookingActivityController controller = new BookingActivityController(activity, "test-key");

    @Test
    void requiresConfiguredKeyAndPreventsCaching() {
        assertThat(controller.list(null).getStatusCode().value()).isEqualTo(403);
        assertThat(controller.list("wrong").getStatusCode().value()).isEqualTo(403);
        assertThat(new BookingActivityController(activity, "").list("").getStatusCode().value()).isEqualTo(403);
        assertThat(controller.list("test-key").getHeaders().getCacheControl()).isEqualTo("no-store");
    }

    @Test
    void tracksFailedChangesAndDeclinesWithoutSensitiveData() throws Exception {
        var target = new BookingController(null, null);
        var req = new MockHttpServletRequest();
        var res = new MockHttpServletResponse();
        req.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "12"));
        var edit = new HandlerMethod(target, "changeItems", Long.class, CustomerId.class,
                com.eventticketing.reservation.dto.ChangeBookingItemsRequest.class);
        activity.preHandle(req, res, edit);
        assertThat(activity.snapshot().getFirst().outcome()).isEqualTo("IN_PROGRESS");
        res.setStatus(409);
        activity.afterCompletion(req, res, edit, null);
        var item = activity.snapshot().getFirst();
        assertThat(item.operation()).isEqualTo("CHANGE_ITEMS");
        assertThat(item.bookingId()).isEqualTo(12L);
        assertThat(item.httpStatus()).isEqualTo(409);
        assertThat(item.outcome()).isEqualTo("FAILED");
        var pay = new HandlerMethod(target, "pay", Long.class, CustomerId.class);
        activity.preHandle(req, res, pay);
        res.setStatus(200);
        var declined = new PaymentResponse(12L, BookingStatus.PENDING_PAYMENT, "secret", false, "private");
        activity.beforeBodyWrite(declined, null, null, null, new ServletServerHttpRequest(req), null);
        activity.afterCompletion(req, res, pay, null);
        assertThat(activity.snapshot().getFirst().outcome()).isEqualTo("FAILED");
        assertThat(activity.snapshot().toString()).doesNotContain("secret", "private");
    }
}
