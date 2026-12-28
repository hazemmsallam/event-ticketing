package com.eventticketing.reservation.repository;

import com.eventticketing.reservation.domain.SeatTicketStock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface SeatTicketStockRepository extends JpaRepository<SeatTicketStock, Long> {
    boolean existsByEventId(Long eventId);

    @Query("select s.tableId from SeatTicketStock s where s.eventId = :eventId and s.tableId is not null")
    Set<Long> assignedTableIds(Long eventId);

    List<SeatTicketStock> findByEventIdAndTableIdIn(Long eventId, Collection<Long> tableIds);

    @Query("select s.seatId from SeatTicketStock s where s.eventId = :eventId and s.seatId is not null")
    Set<Long> assignedSeatIds(Long eventId);

    @Query("""
            select distinct t.seatId from SeatTicketStock t
            join Seat s on s.id = t.seatId where s.layout.id = :hallId
            """)
    Set<Long> protectedSeatIds(Long hallId);

    List<SeatTicketStock> findByEventIdAndSeatIdIn(Long eventId, Collection<Long> seatIds);

    @Query("select s.ticketNumber from SeatTicketStock s where s.ticketNumber in :numbers")
    List<String> existingNumbers(Collection<String> numbers);

    @Query("select s.barcode from SeatTicketStock s where s.barcode in :codes")
    List<String> existingBarcodes(Collection<String> codes);
}
