package com.eventticketing.catalog.repository;

import com.eventticketing.catalog.domain.HallLayout;
import com.eventticketing.catalog.domain.Venue;
import com.eventticketing.catalog.dto.HallLayoutResponse;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface HallLayoutRepository extends JpaRepository<HallLayout, Long> {
    /** All layouts of a physical hall compete for the same time slots. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Venue v where v.id = :venueId")
    Optional<Venue> lockVenueSchedule(Long venueId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select a from ArchitectureTemplate a where a.code = :code")
    Optional<com.eventticketing.catalog.domain.ArchitectureTemplate> lockTemplate(String code);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from HallLayout h where h.venue.id = :venueId order by h.id")
    List<HallLayout> lockVenueLayouts(Long venueId);

    @Override
    @EntityGraph(attributePaths = "venue")
    Optional<HallLayout> findById(Long id);

    /** Serialize seat identity edits with verification of imported tickets. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from HallLayout h where h.id = :id")
    Optional<HallLayout> findByIdForUpdate(Long id);

    @Query("select h from HallLayout h join fetch h.venue v left join fetch v.defaultLayout where h.id = v.id order by h.id")
    List<HallLayout> findVenues();

    @Query("select h.venue.id from HallLayout h where h.id = :id")
    Optional<Long> findVenueId(Long id);

    @Query("select count(h) > 0 from HallLayout h where h.venue.id = :hallId and h.id <> :hallId")
    boolean hasAdditionalLayouts(Long hallId);

    @Query("""
            select count(h) from HallLayout h where h.venue.id = :hallId
            and lower(h.layoutName) = lower(:name)
            """)
    long countLayoutName(Long hallId, String name);

    // Avoid materializing thousands of chairs for each choice in the layout selector.
    @Query("""
            select new com.eventticketing.catalog.dto.HallLayoutResponse(
                h.id, root.id, h.layoutName,
                case when h.id = coalesce(root.defaultLayout.id, root.id) then true else false end,
                h.capacity, (select count(s) from Seat s where s.layout = h),
                (select count(t) from VenueTable t where t.layout = h),
                case when exists (select e.id from Event e where e.layout = h) then true else false end)
            from HallLayout h join h.venue root
            where root.id = :hallId order by h.id
            """)
    List<HallLayoutResponse> listLayouts(Long hallId);

    /** Detect removal of the last chairless table even when the incoming object list is empty. */
    @Query("select count(t) from VenueTable t where t.layout.id = :hallId")
    long countTables(Long hallId);

    interface GaCapacity {
        Long getId();
        Integer getCapacity();
    }

    /** Preflight without loading entities into the persistence context before locking. */
    @Query("""
            select s.id as id, s.capacity as capacity from Section s
            where s.layout.id = :hallId and s.bookingMode = com.eventticketing.catalog.domain.SectionBookingMode.GENERAL_ADMISSION
            """)
    List<GaCapacity> findGaCapacities(Long hallId);
}
