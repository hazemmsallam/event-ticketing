package com.eventticketing.catalog.repository;

import com.eventticketing.catalog.domain.Seat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findByLayoutIdOrderByRowIndexAscSeatNumberAsc(Long hallId);

    @org.springframework.data.jpa.repository.Query("""
            select new com.eventticketing.catalog.repository.SeatIdentity(s.id, sec.id)
            from Seat s left join s.section sec where s.layout.id = :hallId
            """)
    List<SeatIdentity> findIdentities(Long hallId);

    interface SectionCount {
        Long getSectionId();
        long getAvailable();
    }

    @org.springframework.data.jpa.repository.Query("""
            select s.section.id as sectionId, count(s) as available
            from Seat s where s.layout.id = :hallId and s.section is not null
              and not exists (select e.id from Event e join e.blockedSeatIds blocked
                              where e.id = :eventId and blocked = s.id)
              and (:external = false or exists (
                select st.id from SeatTicketStock st where st.eventId = :eventId and st.seatId = s.id))
              and not exists (select bs.id from BookingSeat bs
                where bs.event.id = :eventId and bs.seat = s and
                  (bs.status = com.eventticketing.reservation.domain.BookingSeatStatus.BOOKED
                   or (bs.status = com.eventticketing.reservation.domain.BookingSeatStatus.HELD
                       and bs.booking.expiresAt > :now)))
            group by s.section.id
            """)
    List<SectionCount> countAvailable(Long eventId, Long hallId, java.time.Instant now, boolean external);

    long countByLayoutId(Long hallId);
}
