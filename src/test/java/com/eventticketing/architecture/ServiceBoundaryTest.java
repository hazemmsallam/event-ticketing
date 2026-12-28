package com.eventticketing.architecture;

import com.eventticketing.catalog.domain.Event;
import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Venue;
import com.eventticketing.catalog.service.EventSales;
import com.eventticketing.catalog.service.EventService;
import com.eventticketing.catalog.service.HallService;
import com.eventticketing.catalog.service.LayoutSales;
import com.eventticketing.reservation.service.PaymentOperations;
import com.eventticketing.reservation.service.PaymentService;
import com.eventticketing.reservation.service.ReservationService;
import com.eventticketing.web.admin.SeatBlockController;
import com.eventticketing.web.admin.StadiumMediaController;
import jakarta.persistence.Table;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class ServiceBoundaryTest {
    @Test
    void controllersDelegateTransactionsAndPersistence() {
        for (var type : java.util.List.of(SeatBlockController.class, StadiumMediaController.class)) {
            assertThat(type.isAnnotationPresent(Transactional.class)).isFalse();
            assertThat(type.getDeclaredMethods()).noneMatch(m -> m.isAnnotationPresent(Transactional.class));
            assertThat(type.getDeclaredFields()).noneMatch(f -> Repository.class.isAssignableFrom(f.getType()));
        }
    }

    @Test
    void consumersDependOnNarrowerContracts() {
        assertThat(Arrays.stream(EventService.class.getDeclaredFields()).map(f -> f.getType().getName()))
                .contains(EventSales.class.getName()).noneMatch(n -> n.contains(".reservation."));
        assertThat(Arrays.stream(HallService.class.getConstructors()[0].getParameterTypes()).map(Class::getName))
                .contains(LayoutSales.class.getName()).noneMatch(n -> n.contains(".reservation."));
        assertThat(Arrays.stream(PaymentService.class.getDeclaredFields()).map(f -> f.getType().getName()))
                .contains(PaymentOperations.class.getName()).doesNotContain(ReservationService.class.getName());
    }

    @Test
    void explicitLayoutHasTheSamePhysicalIdentity() throws Exception {
        assertThat(Event.class.getMethod("getLayout").getReturnType()).isEqualTo(HallLayout.class);
        assertThat(HallLayout.class.getAnnotation(Table.class).name()).isEqualTo("hall_layout");
        assertThat(Venue.class.getAnnotation(Table.class).name()).isEqualTo("hall");
    }

    @Test
    void recoveryAndCancellationKeepTheirTransactionSemantics() throws Exception {
        var failure = ReservationService.class.getMethod("recordReconcileFailure", Long.class, String.class);
        var release = ReservationService.class.getMethod("releaseCancelledEventHolds", Event.class);
        assertThat(failure.getAnnotation(Transactional.class).propagation()).isEqualTo(Propagation.REQUIRES_NEW);
        assertThat(release.getAnnotation(Transactional.class).propagation()).isEqualTo(Propagation.MANDATORY);
        assertThat(PaymentService.class.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(PaymentService.class.getMethod("pay", Long.class, String.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
    }
}
