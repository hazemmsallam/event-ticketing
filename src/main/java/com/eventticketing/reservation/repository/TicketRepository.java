package com.eventticketing.reservation.repository;

import com.eventticketing.reservation.domain.Ticket;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface TicketRepository extends JpaRepository<Ticket, Long> {

    boolean existsByEventId(Long eventId);

    List<Ticket> findByBookingIdOrderByIdAsc(Long bookingId);

    long countByEventIdAndSeatIdIsNotNull(Long eventId);

    long countByEventIdAndTableIdIsNotNullAndSeatIdIsNull(Long eventId);

    @Query("select t.ticketNumber from Ticket t where t.ticketNumber in :numbers")
    List<String> issuedNumbers(Collection<String> numbers);
}
