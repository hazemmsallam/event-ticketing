package com.eventticketing.reservation.service;

import com.eventticketing.catalog.domain.Seat;
import com.eventticketing.catalog.domain.VenueTable;
import com.eventticketing.common.exception.BusinessRuleException;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** One section, including unavailable seats. Numbering is only a fallback for old layouts without geometry. */
final class SeatOrder {
    private SeatOrder() {}

    record Row(int index, String label, String tableKey, String standKey) {}
    record Block(Row row, int number, boolean table, boolean circular, List<Seat> seats) {}
    record Table(String label, double x, double y, double radius, String key) {
        Table(String label, double x, double y, double radius) {
            this(label, x, y, radius, null);
        }

        static Table fromFootprint(String label, String key, int x, int y, int width, int depth) {
            return new Table(label, x + width / 2.0, y + depth / 2.0, Math.hypot(width, depth) / 2, key);
        }
    }

    static List<Table> tables(List<VenueTable> tables) {
        return tables.stream().filter(t -> t.getLabel() != null
                && t.getLayoutX() != null && t.getLayoutY() != null && t.getLayoutWidth() != null && t.getLayoutDepth() != null)
                .map(t -> Table.fromFootprint(t.getLabel(), t.getTableKey(), t.getLayoutX(),
                        t.getLayoutY(), t.getLayoutWidth(), t.getLayoutDepth()))
                .toList();
    }

    static List<Block> blocks(List<Seat> section, List<Table> tables) {
        return blocks(section, tables, Seat::getStandKey);
    }

    static List<Block> blocks(List<Seat> section, List<Table> tables, Function<Seat, String> physicalKey) {
        return blocks(section, tables, physicalKey, Seat::getTableKey);
    }

    static List<Block> blocks(List<Seat> section, List<Table> tables, Function<Seat, String> physicalKey,
                              Function<Seat, String> tableKey) {
        var rows = section.stream().collect(Collectors.groupingBy(
                s -> new Row(s.getRowIndex(), s.getRowLabel(), tableKey.apply(s), physicalKey.apply(s)),
                LinkedHashMap::new, Collectors.toList()));
        List<Block> blocks = new ArrayList<>();
        rows.forEach((row, seats) -> orderRow(row, seats, tables, blocks));
        return blocks;
    }

    private static void orderRow(Row row, List<Seat> seats, List<Table> tables, List<Block> blocks) {
        boolean located = seats.stream().allMatch(SeatOrder::located);
        Table table = row.standKey() == null && located && row.label() != null && !tables.isEmpty()
                ? matchTable(row, seats, tables) : null;
        if (!located) {
            seats.sort(Comparator.comparingInt(Seat::getSeatNumber));
        } else if (table != null) {
            seats.sort(Comparator.comparingDouble(s -> Math.atan2(x(s)-table.x(), table.y()-y(s))));
        } else {
            // Use the chord of the row, including sloped, vertical and arced rows.
            // A fixed starting end makes editing a display number order-independent.
            var seed = seats.stream().min(Comparator.comparingDouble(SeatOrder::x).thenComparingDouble(SeatOrder::y)).orElseThrow();
            var end = farthest(seats, seed);
            var start = farthest(seats, end);
            double dx = x(end)-x(start), dy = y(end)-y(start);
            seats.sort(Comparator.<Seat>comparingDouble(s -> x(s)*dx + y(s)*dy)
                    .thenComparingDouble(SeatOrder::x).thenComparingDouble(SeatOrder::y));
        }

        var manual = seats.stream().filter(s -> s.getAssignmentBlock() != null)
                .collect(Collectors.groupingBy(Seat::getAssignmentBlock, TreeMap::new, Collectors.toList()));
        manual.forEach((id, members) -> {
            members.sort(Comparator.comparingInt(Seat::getAssignmentPosition));
            for (int i=1; i<members.size(); i++) {
                if (members.get(i).getAssignmentPosition().equals(members.get(i-1).getAssignmentPosition()))
                    throw new BusinessRuleException("Duplicate assignment position in row " + row.label() + ".");
            }
            blocks.add(new Block(row, id, table != null, false, members));
        });
        double pitch = located ? typicalPitch(seats, table != null) : 0;
        boolean ring = table != null && manual.isEmpty();
        // For sparse table edges start after a physical break, so we neither
        // bridge the missing chairs nor lose real neighbours at the angle seam.
        if (ring) {
            for (int i=0; i<seats.size(); i++) {
                if (distance(seats.get(i),seats.get((i+1)%seats.size())) > pitch*1.8) {
                    Collections.rotate(seats,-i-1);
                    ring=false;
                    break;
                }
            }
        }
        int block = 0;
        List<Seat> members = null;
        Seat previous = null;
        for (var seat : seats) {
            if (seat.getAssignmentBlock() != null) {
                previous = null; // do not join the two sides of a manual block
                continue;
            }
            if (previous == null || (table == null ? !neighbours(previous,seat,located,pitch)
                    : distance(previous,seat) > pitch*1.8)) {
                do { block++; } while (manual.containsKey(block));
                members = new ArrayList<>();
                blocks.add(new Block(row, block, table != null, ring, members));
            }
            members.add(seat);
            previous = seat;
        }
    }

    private static Table matchTable(Row row, List<Seat> seats, List<Table> tables) {
        if (row.tableKey() != null) {
            return tables.stream().filter(t -> row.tableKey().equals(t.key())).findFirst().orElse(null);
        }
        // Only legacy drawings need label and proximity matching.
        double cx = seats.stream().mapToDouble(SeatOrder::x).average().orElseThrow();
        double cy = seats.stream().mapToDouble(SeatOrder::y).average().orElseThrow();
        String legacy = row.label().replaceFirst("^[^0-9]+", "");
        return tables.stream().filter(t -> t.key() == null && !t.label().isBlank() &&
                        (row.label().equals(t.label()) || legacy.equals(t.label())))
                .filter(t -> Math.hypot(cx-t.x(), cy-t.y()) <= t.radius()+2.5*size(seats.getFirst()))
                .min(Comparator.comparingDouble(t -> Math.hypot(cx-t.x(), cy-t.y()))).orElse(null);
    }

    private static Seat farthest(List<Seat> seats, Seat from) {
        return seats.stream().max(Comparator.<Seat>comparingDouble(s -> distance(from,s))
                .thenComparingDouble(SeatOrder::x).thenComparingDouble(SeatOrder::y)).orElseThrow();
    }

    private static double typicalPitch(List<Seat> seats, boolean ring) {
        if (seats.size() < 2) return 0;
        double[] gaps = new double[seats.size() - (ring ? 0 : 1)];
        for (int i=0; i<gaps.length; i++) gaps[i] = distance(seats.get(i), seats.get((i+1)%seats.size()));
        Arrays.sort(gaps);
        return gaps[(gaps.length-1)/2];
    }

    private static boolean neighbours(Seat a, Seat b, boolean located, double pitch) {
        if (!located) return b.getSeatNumber() == a.getSeatNumber()+1;
        double distance = distance(a,b);
        // A deleted chair or a wider aisle interrupts an otherwise regular row.
        return distance > 0 && distance <= Math.min(pitch*1.65, 1.95*Math.max(size(a),size(b)));
    }

    private static double size(Seat s) {
        return s.getLayoutWidth() != null ? s.getLayoutWidth() : 18;
    }
    private static boolean located(Seat s) { return s.getLayoutX()!=null && s.getLayoutY()!=null; }
    private static double x(Seat s) { return s.getLayoutX()+size(s)/2; }
    private static double y(Seat s) { return s.getLayoutY()+(s.getLayoutHeight()==null?size(s):s.getLayoutHeight())/2; }

    static double distance(Seat a, Seat b) {
        if (!located(a) || !located(b))
            return Math.hypot(a.getSeatNumber()-b.getSeatNumber(), a.getRowIndex()-b.getRowIndex());
        return Math.hypot(x(a)-x(b), y(a)-y(b));
    }
}
