package com.eventticketing.catalog.service;

import com.eventticketing.catalog.domain.*;
import com.eventticketing.catalog.dto.TableOffer;
import com.eventticketing.common.exception.BusinessRuleException;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/** Resolve one policy per physical table for this event. Membership is explicit, never positional. */
public final class TablePlan {
    private final Map<Long, TableOffer> offers = new LinkedHashMap<>();
    private final Map<Long, TableOffer> owners = new HashMap<>();

    public TablePlan(Event event) {
        var hall = event.getHall();
        var configured = hall.getLayoutObjects().stream().filter(t -> t.getTableKey() != null).toList();
        if (configured.isEmpty()) return;
        Map<Long, EventTableOverride> overrides = event.getTableOverrides().stream()
                .collect(Collectors.toMap(EventTableOverride::getTableId, o -> o));
        Map<String, List<Seat>> members = hall.getSeats().stream().filter(s -> s.getTableKey() != null)
                .collect(Collectors.groupingBy(Seat::getTableKey));
        for (var table : configured) {
            var override = overrides.remove(table.getId());
            String selling = override == null ? table.getSellingMode() : override.getSellingMode();
            String ticket = override == null ? table.getTicketMode() : override.getTicketMode();
            Section section = table.getSection();
            List<Seat> seats = members.getOrDefault(table.getTableKey(), List.of());
            List<Long> ids = seats.stream().map(Seat::getId).sorted().toList();
            int capacity = ids.isEmpty() ? table.getGuestCapacity() : ids.size();
            if (table.getObjectType() != LayoutObjectType.TABLE || section == null
                    || section.getBookingMode() != SectionBookingMode.SEATED || capacity <= 0
                    || seats.stream().anyMatch(s -> s.getSection() == null
                    || !section.getId().equals(s.getSection().getId()))) {
                throw new BusinessRuleException("Check the section and chairs for table " + table.getLabel());
            }
            boolean whole = "WHOLE_TABLE".equals(selling);
            boolean single = "PER_TABLE".equals(ticket);
            if ((!whole && !"INDIVIDUAL_SEATS".equals(selling)) || (!single && !"PER_SEAT".equals(ticket))
                    || (ids.isEmpty() && !single) || (!whole && single)
                    || (!whole && override != null && override.getPrice() != null)) {
                throw new BusinessRuleException("Invalid sale or ticket option for table " + table.getLabel());
            }
            BigDecimal price = override == null ? null : override.getPrice();
            if (price == null) {
                price = event.getPricing().stream().filter(p -> p.getSection().getId().equals(section.getId()))
                        .map(EventPricing::getPrice).findFirst().orElse(null);
            }
            BigDecimal fee = Objects.requireNonNullElse(section.getServiceFeePerTicket(), BigDecimal.ONE)
                    .multiply(BigDecimal.valueOf(whole && !single ? capacity : 1));
            var offer = new TableOffer(table.getId(), section.getId(), section.getName(), table.getLabel(),
                    capacity, ids, selling, ticket, price, fee, override != null,
                    override == null ? null : override.getPrice());
            offers.put(table.getId(), offer);
            if (whole) ids.forEach(id -> owners.put(id, offer));
        }
        if (!overrides.isEmpty()) throw new BusinessRuleException("Table not found in this hall.");
    }

    public List<TableOffer> all() { return List.copyOf(offers.values()); }
    public List<TableOffer> whole() { return offers.values().stream().filter(TableOffer::whole).toList(); }
    public TableOffer owner(Long seatId) { return owners.get(seatId); }
    public boolean individual(Long seatId) { return !owners.containsKey(seatId); }

    public List<TableOffer> select(List<Long> tableIds) {
        if (tableIds == null || tableIds.isEmpty()) return List.of();
        Set<Long> distinct = new LinkedHashSet<>(tableIds);
        if (distinct.contains(null) || distinct.size() != tableIds.size()) {
            throw new BusinessRuleException("Table ids must be non-null and unique.");
        }
        return distinct.stream().sorted().map(id -> {
            var offer = offers.get(id);
            if (offer == null || !offer.whole() || offer.price() == null) {
                throw new BusinessRuleException("Select a whole table offered by this event.");
            }
            return offer;
        }).toList();
    }
}
