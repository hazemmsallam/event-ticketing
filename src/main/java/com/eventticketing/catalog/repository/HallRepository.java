package com.eventticketing.catalog.repository;

import com.eventticketing.catalog.domain.Hall;
import com.eventticketing.catalog.dto.HallLayoutResponse;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface HallRepository extends JpaRepository<Hall, Long> {
    /** Serialize seat identity edits with verification of imported tickets. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from Hall h where h.id = :id")
    Optional<Hall> findByIdForUpdate(Long id);

    @Query("select h from Hall h left join fetch h.defaultLayout where h.layoutParent is null order by h.id")
    List<Hall> findVenues();

    @Query("select coalesce(h.layoutParent.id, h.id) from Hall h where h.id = :id")
    Optional<Long> findVenueId(Long id);

    boolean existsByLayoutParentId(Long hallId);

    @Query("""
            select count(h) from Hall h where (h.id = :hallId or h.layoutParent.id = :hallId)
            and lower(h.layoutName) = lower(:name)
            """)
    long countLayoutName(Long hallId, String name);

    // Avoid materializing thousands of chairs for each choice in the layout selector.
    @Query("""
            select new com.eventticketing.catalog.dto.HallLayoutResponse(
                h.id, coalesce(h.layoutParent.id, h.id), h.layoutName,
                case when h.id = coalesce(root.defaultLayout.id, root.id) then true else false end,
                h.capacity, (select count(s) from Seat s where s.hall = h),
                (select count(t) from LayoutObject t where t.hall = h
                    and t.objectType = com.eventticketing.catalog.domain.LayoutObjectType.TABLE),
                case when exists (select e.id from Event e where e.hall = h) then true else false end)
            from Hall h join Hall root on root.id = coalesce(h.layoutParent.id, h.id)
            where root.id = :hallId order by h.id
            """)
    List<HallLayoutResponse> listLayouts(Long hallId);

    /** Detect removal of the last chairless table even when the incoming object list is empty. */
    @Query("select count(t) from LayoutObject t where t.hall.id = :hallId and t.objectType = com.eventticketing.catalog.domain.LayoutObjectType.TABLE")
    long countTables(Long hallId);

    interface GaCapacity {
        Long getId();
        Integer getCapacity();
    }

    /** Preflight without loading entities into the persistence context before locking. */
    @Query("""
            select s.id as id, s.capacity as capacity from Section s
            where s.hall.id = :hallId and s.bookingMode = com.eventticketing.catalog.domain.SectionBookingMode.GENERAL_ADMISSION
            """)
    List<GaCapacity> findGaCapacities(Long hallId);
}
